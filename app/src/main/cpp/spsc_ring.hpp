#ifndef RELIC_SPSC_RING_HPP
#define RELIC_SPSC_RING_HPP

#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>

namespace relic {

template <typename T, std::size_t Capacity>
class SpscRingBuffer {
    static_assert((Capacity & (Capacity - 1)) == 0, "Capacity must be power of two");

public:
    SpscRingBuffer() noexcept : write_idx_(0), read_idx_(0) {}

    bool try_push(const T& item) noexcept {
        const std::uint32_t current_write = write_idx_.load(std::memory_order_relaxed);
        const std::uint32_t next_write = (current_write + 1U) & kMask;
        if (next_write == read_idx_.load(std::memory_order_acquire)) {
            return false;
        }
        buffer_[current_write] = item;
        write_idx_.store(next_write, std::memory_order_release);
        return true;
    }

    bool try_pop(T& out) noexcept {
        const std::uint32_t current_read = read_idx_.load(std::memory_order_relaxed);
        if (current_read == write_idx_.load(std::memory_order_acquire)) {
            return false;
        }
        out = buffer_[current_read];
        read_idx_.store((current_read + 1U) & kMask, std::memory_order_release);
        return true;
    }

    std::size_t size_approx() const noexcept {
        const std::uint32_t w = write_idx_.load(std::memory_order_acquire);
        const std::uint32_t r = read_idx_.load(std::memory_order_acquire);
        return (w - r) & kMask;
    }

    void reset() noexcept {
        read_idx_.store(0, std::memory_order_release);
        write_idx_.store(0, std::memory_order_release);
    }

private:
    static constexpr std::uint32_t kMask = static_cast<std::uint32_t>(Capacity - 1);
    alignas(64) std::atomic<std::uint32_t> write_idx_;
    alignas(64) std::atomic<std::uint32_t> read_idx_;
    alignas(64) std::array<T, Capacity> buffer_{};
};

}

#endif
