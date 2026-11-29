#ifndef RELIC_SHM_RING_VIEW_HPP
#define RELIC_SHM_RING_VIEW_HPP

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <type_traits>
#include <sys/mman.h>
#include <unistd.h>
#include "relic_protocol.h"

namespace relic {

// std::atomic_ref belum tersedia di libc++ NDK r27, jadi dibuat pembungkus
// tipis di atas builtin __atomic (lock-free, aman untuk shared memory).
class AtomicU32Ref {
public:
    explicit AtomicU32Ref(uint32_t& v) noexcept : p_(&v) {}
    uint32_t load(std::memory_order o) const noexcept {
        return __atomic_load_n(p_, to_builtin(o));
    }
    void store(uint32_t v, std::memory_order o) noexcept {
        __atomic_store_n(p_, v, to_builtin(o));
    }
private:
    static constexpr int to_builtin(std::memory_order o) noexcept {
        switch (o) {
            case std::memory_order_relaxed: return __ATOMIC_RELAXED;
            case std::memory_order_acquire: return __ATOMIC_ACQUIRE;
            case std::memory_order_release: return __ATOMIC_RELEASE;
            case std::memory_order_acq_rel: return __ATOMIC_ACQ_REL;
            default: return __ATOMIC_SEQ_CST;
        }
    }
    uint32_t* p_;
};

template <typename T>
class SharedRingView {
public:
    static_assert(std::is_trivially_copyable_v<T>);

    SharedRingView() noexcept = default;

    ~SharedRingView() noexcept {
        detach();
    }

    SharedRingView(const SharedRingView&) = delete;
    SharedRingView& operator=(const SharedRingView&) = delete;

    bool attach(int source_fd) noexcept {
        detach();
        if (source_fd < 0) {
            return false;
        }
        const int dup_fd = dup(source_fd);
        if (dup_fd < 0) {
            return false;
        }
        const std::size_t total = sizeof(RelicSharedRingHeader) + (sizeof(T) * RELIC_RING_CAPACITY);
        void* mapped = mmap(nullptr, total, PROT_READ | PROT_WRITE, MAP_SHARED, dup_fd, 0);
        if (mapped == MAP_FAILED) {
            close(dup_fd);
            return false;
        }
        auto* hdr = static_cast<RelicSharedRingHeader*>(mapped);
        if (hdr->magic != RELIC_PROTO_MAGIC ||
            hdr->version != RELIC_PROTO_VERSION ||
            hdr->capacity != RELIC_RING_CAPACITY ||
            hdr->entry_size != sizeof(T)) {
            munmap(mapped, total);
            close(dup_fd);
            return false;
        }
        fd_ = dup_fd;
        base_ = static_cast<uint8_t*>(mapped);
        total_bytes_ = total;
        return true;
    }

    void detach() noexcept {
        if (base_ != nullptr) {
            munmap(base_, total_bytes_);
            base_ = nullptr;
            total_bytes_ = 0;
        }
        if (fd_ >= 0) {
            close(fd_);
            fd_ = -1;
        }
    }

    bool is_attached() const noexcept {
        return base_ != nullptr;
    }

    bool try_push(const T& item) noexcept {
        if (base_ == nullptr) {
            return false;
        }
        auto* hdr = reinterpret_cast<RelicSharedRingHeader*>(base_);
        AtomicU32Ref write_ref(hdr->write_index);
        AtomicU32Ref read_ref(hdr->read_index);
        const uint32_t w = write_ref.load(std::memory_order_relaxed);
        const uint32_t next = (w + 1U) & RELIC_RING_MASK;
        if (next == read_ref.load(std::memory_order_acquire)) {
            return false;
        }
        auto* slots = reinterpret_cast<T*>(base_ + sizeof(RelicSharedRingHeader));
        slots[w] = item;
        write_ref.store(next, std::memory_order_release);
        return true;
    }

    bool try_pop(T& out) noexcept {
        if (base_ == nullptr) {
            return false;
        }
        auto* hdr = reinterpret_cast<RelicSharedRingHeader*>(base_);
        AtomicU32Ref write_ref(hdr->write_index);
        AtomicU32Ref read_ref(hdr->read_index);
        const uint32_t r = read_ref.load(std::memory_order_relaxed);
        if (r == write_ref.load(std::memory_order_acquire)) {
            return false;
        }
        auto* slots = reinterpret_cast<T*>(base_ + sizeof(RelicSharedRingHeader));
        out = slots[r];
        const uint32_t next = (r + 1U) & RELIC_RING_MASK;
        read_ref.store(next, std::memory_order_release);
        return true;
    }

private:
    int fd_ = -1;
    uint8_t* base_ = nullptr;
    std::size_t total_bytes_ = 0;
};

}

#endif
