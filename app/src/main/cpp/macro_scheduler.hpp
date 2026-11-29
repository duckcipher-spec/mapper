#ifndef RELIC_MACRO_SCHEDULER_HPP
#define RELIC_MACRO_SCHEDULER_HPP

#include <array>
#include <atomic>
#include <cstdint>
#include <thread>
#include "relic_protocol.h"
#include "spsc_ring.hpp"

namespace relic {

struct MacroPrecisionStats {
    uint64_t sample_count = 0;
    uint64_t total_abs_dev_ns = 0;
    uint64_t max_abs_dev_ns = 0;
};

struct MacroChannel {
    std::atomic<bool> active{false};
    std::atomic<uint32_t> interval_ms{40};
    std::atomic<int32_t> x_abs{0};
    std::atomic<int32_t> y_abs{0};
    std::atomic<uint8_t> slot{11};
    std::atomic<int32_t> tracking_id{500};
    uint64_t next_fire_ns{0};
    uint64_t expected_fire_ns{0};
    bool finger_down{false};
};

class MacroScheduler {
public:
    static constexpr std::size_t kMaxMacros = 4;
    static constexpr uint8_t kMinMacroSlot = 11;
    static constexpr uint8_t kMaxMacroSlot = 14;

    explicit MacroScheduler(SpscRingBuffer<RelicTouchCommand, RELIC_RING_CAPACITY>& out_ring) noexcept;
    ~MacroScheduler();

    MacroScheduler(const MacroScheduler&) = delete;
    MacroScheduler& operator=(const MacroScheduler&) = delete;

    void start();
    void stop();

    void configure_channel(std::size_t index, uint8_t slot, int32_t x_abs, int32_t y_abs, uint32_t interval_ms) noexcept;
    void set_channel_active(std::size_t index, bool active) noexcept;
    void deactivate_all() noexcept;
    void step_at(uint64_t now_ns) noexcept;
    bool has_any_active() const noexcept;
    uint64_t emitted_pulses() const noexcept { return emitted_pulses_.load(std::memory_order_relaxed); }
    MacroPrecisionStats snapshot_precision() const noexcept;

private:
    void worker_loop() noexcept;
    uint64_t earliest_deadline_ns(uint64_t now_ns) const noexcept;
    static uint64_t monotonic_now_ns() noexcept;

    SpscRingBuffer<RelicTouchCommand, RELIC_RING_CAPACITY>& out_ring_;
    std::array<MacroChannel, kMaxMacros> channels_{};
    std::atomic<bool> running_{false};
    std::atomic<uint64_t> emitted_pulses_{0};
    std::atomic<uint64_t> precision_samples_{0};
    std::atomic<uint64_t> precision_total_dev_ns_{0};
    std::atomic<uint64_t> precision_max_dev_ns_{0};
    std::thread worker_;
};

}

#endif
