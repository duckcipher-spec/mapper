#include "macro_scheduler.hpp"
#include <algorithm>
#include <ctime>

namespace relic {

MacroScheduler::MacroScheduler(SpscRingBuffer<RelicTouchCommand, RELIC_RING_CAPACITY>& out_ring) noexcept
    : out_ring_(out_ring) {
    for (std::size_t i = 0; i < kMaxMacros; ++i) {
        channels_[i].slot.store(static_cast<uint8_t>(kMinMacroSlot + i), std::memory_order_relaxed);
        channels_[i].tracking_id.store(static_cast<int32_t>(500 + i * 32), std::memory_order_relaxed);
    }
}

MacroScheduler::~MacroScheduler() {
    stop();
}

void MacroScheduler::start() {
    bool expected = false;
    if (!running_.compare_exchange_strong(expected, true, std::memory_order_acq_rel)) {
        return;
    }
    worker_ = std::thread(&MacroScheduler::worker_loop, this);
}

void MacroScheduler::stop() {
    if (!running_.exchange(false, std::memory_order_acq_rel)) {
        return;
    }
    if (worker_.joinable()) {
        worker_.join();
    }
    deactivate_all();
    step_at(monotonic_now_ns());
}

void MacroScheduler::configure_channel(
    std::size_t index,
    uint8_t slot,
    int32_t x_abs,
    int32_t y_abs,
    uint32_t interval_ms
) noexcept {
    if (index >= kMaxMacros) {
        return;
    }
    const uint8_t isolated_slot = std::clamp<uint8_t>(slot, kMinMacroSlot, kMaxMacroSlot);
    auto& ch = channels_[index];
    ch.slot.store(isolated_slot, std::memory_order_relaxed);
    ch.x_abs.store(x_abs, std::memory_order_relaxed);
    ch.y_abs.store(y_abs, std::memory_order_relaxed);
    ch.interval_ms.store(std::clamp(interval_ms, 1U, 1000U), std::memory_order_release);
}

void MacroScheduler::set_channel_active(std::size_t index, bool active) noexcept {
    if (index >= kMaxMacros) {
        return;
    }
    channels_[index].active.store(active, std::memory_order_release);
}

void MacroScheduler::deactivate_all() noexcept {
    for (auto& ch : channels_) {
        ch.active.store(false, std::memory_order_release);
    }
}

bool MacroScheduler::has_any_active() const noexcept {
    for (const auto& ch : channels_) {
        if (ch.active.load(std::memory_order_acquire) || ch.finger_down) {
            return true;
        }
    }
    return false;
}

MacroPrecisionStats MacroScheduler::snapshot_precision() const noexcept {
    MacroPrecisionStats st{};
    st.sample_count = precision_samples_.load(std::memory_order_relaxed);
    st.total_abs_dev_ns = precision_total_dev_ns_.load(std::memory_order_relaxed);
    st.max_abs_dev_ns = precision_max_dev_ns_.load(std::memory_order_relaxed);
    return st;
}

uint64_t MacroScheduler::monotonic_now_ns() noexcept {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<uint64_t>(ts.tv_sec) * 1000000000ULL + static_cast<uint64_t>(ts.tv_nsec);
}

void MacroScheduler::step_at(uint64_t now_ns) noexcept {
    for (std::size_t i = 0; i < kMaxMacros; ++i) {
        auto& ch = channels_[i];
        const bool is_active = ch.active.load(std::memory_order_acquire);
        if (!is_active) {
            if (ch.finger_down) {
                RelicTouchCommand up{};
                up.timestamp_ns = now_ns;
                up.slot = ch.slot.load(std::memory_order_relaxed);
                up.action = RELIC_TOUCH_UP;
                up.tracking_id = -1;
                up.x_abs = ch.x_abs.load(std::memory_order_relaxed);
                up.y_abs = ch.y_abs.load(std::memory_order_relaxed);
                out_ring_.try_push(up);
                ch.finger_down = false;
            }
            ch.next_fire_ns = 0;
            ch.expected_fire_ns = 0;
            continue;
        }

        if (ch.next_fire_ns == 0) {
            ch.next_fire_ns = now_ns;
            ch.expected_fire_ns = now_ns;
        }

        if (now_ns >= ch.next_fire_ns) {
            const uint64_t half_period_ns =
                std::max<uint64_t>(500000ULL, static_cast<uint64_t>(ch.interval_ms.load(std::memory_order_acquire)) * 500000ULL);
            if (ch.expected_fire_ns > 0 && now_ns >= ch.expected_fire_ns) {
                const uint64_t dev_ns = now_ns - ch.expected_fire_ns;
                precision_samples_.fetch_add(1, std::memory_order_relaxed);
                precision_total_dev_ns_.fetch_add(dev_ns, std::memory_order_relaxed);
                uint64_t prev_max = precision_max_dev_ns_.load(std::memory_order_relaxed);
                while (dev_ns > prev_max && !precision_max_dev_ns_.compare_exchange_weak(
                           prev_max, dev_ns, std::memory_order_relaxed)) {
                }
            }

            RelicTouchCommand cmd{};
            cmd.timestamp_ns = now_ns;
            cmd.slot = ch.slot.load(std::memory_order_relaxed);
            cmd.x_abs = ch.x_abs.load(std::memory_order_relaxed);
            cmd.y_abs = ch.y_abs.load(std::memory_order_relaxed);
            if (!ch.finger_down) {
                const int32_t tid = ch.tracking_id.fetch_add(1, std::memory_order_relaxed);
                cmd.action = RELIC_TOUCH_DOWN;
                cmd.tracking_id = tid;
                ch.finger_down = true;
                emitted_pulses_.fetch_add(1, std::memory_order_relaxed);
            } else {
                cmd.action = RELIC_TOUCH_UP;
                cmd.tracking_id = -1;
                ch.finger_down = false;
            }
            out_ring_.try_push(cmd);

            ch.next_fire_ns += half_period_ns;
            if (ch.next_fire_ns + half_period_ns < now_ns) {
                ch.next_fire_ns = now_ns + half_period_ns;
            }
            ch.expected_fire_ns = ch.next_fire_ns;
        }
    }
}

uint64_t MacroScheduler::earliest_deadline_ns(uint64_t now_ns) const noexcept {
    uint64_t target = now_ns + 2000000ULL;
    for (const auto& ch : channels_) {
        if (ch.active.load(std::memory_order_acquire)) {
            if (ch.next_fire_ns == 0) {
                return now_ns + 250000ULL;
            }
            if (ch.next_fire_ns < target) {
                target = ch.next_fire_ns;
            }
        }
    }
    return std::max<uint64_t>(now_ns + 250000ULL, target);
}

void MacroScheduler::worker_loop() noexcept {
    while (running_.load(std::memory_order_acquire)) {
        const uint64_t now_ns = monotonic_now_ns();
        step_at(now_ns);

        const uint64_t wake_ns = earliest_deadline_ns(monotonic_now_ns());
        timespec abs_ts{};
        abs_ts.tv_sec = static_cast<time_t>(wake_ns / 1000000000ULL);
        abs_ts.tv_nsec = static_cast<long>(wake_ns % 1000000000ULL);
        clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &abs_ts, nullptr);
    }
}

}
