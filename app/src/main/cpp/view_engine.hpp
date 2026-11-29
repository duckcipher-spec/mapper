#ifndef RELIC_VIEW_ENGINE_HPP
#define RELIC_VIEW_ENGINE_HPP

#include <cstdint>
#include "one_euro_filter.hpp"
#include "relic_protocol.h"

namespace relic {

struct ViewParams {
    float sensitivity_x = 4.5f;
    float sensitivity_y = 4.0f;
    float acceleration = 0.25f;
    float anti_jitter_min_cutoff = 1.4f;
    float anti_jitter_beta = 0.02f;
    float aim_assist_strength = 0.35f;
    bool aim_pc_enabled = true;
    bool anti_stutter_enabled = true;
    float anchor_x = 0.68f;
    float anchor_y = 0.50f;
    float joystick_exclusion_x = 0.36f;
    float edit_g_hidden_offset = 0.50f;
    uint8_t primary_slot = 1;
    uint8_t leapfrog_slot = 2;
};

struct TouchEmitBatch {
    RelicTouchCommand commands[4]{};
    std::uint32_t count = 0;

    void push(const RelicTouchCommand& cmd) noexcept {
        if (count < 4U) {
            commands[count++] = cmd;
        }
    }
};

class ViewEngine {
public:
    static float map_sensitivity_curve(float sensitivity_0_to_10) noexcept;
    static float map_acceleration_gain(float acceleration, float speed_counts_per_sec) noexcept;

    ViewEngine() noexcept;

    void configure(const ViewParams& params, int32_t screen_w, int32_t screen_h) noexcept;
    void set_active(bool active, uint64_t now_ns, TouchEmitBatch& out) noexcept;
    void process_delta(float raw_dx, float raw_dy, uint64_t now_ns, TouchEmitBatch& out) noexcept;
    bool is_active() const noexcept { return active_; }
    uint8_t current_slot() const noexcept { return active_slot_; }
    int32_t current_x() const noexcept { return static_cast<int32_t>(cur_x_); }
    int32_t current_y() const noexcept { return static_cast<int32_t>(cur_y_); }
    float min_bound_x() const noexcept;
    float max_bound_x() const noexcept;
    float min_bound_y() const noexcept;
    float max_bound_y() const noexcept;
    uint32_t leapfrog_count() const noexcept { return leapfrog_count_; }
    const ViewParams& params() const noexcept { return params_; }

private:
    bool needs_reanchor(float next_x, float next_y) const noexcept;
    void perform_leapfrog(uint64_t now_ns, float delta_x, float delta_y, TouchEmitBatch& out) noexcept;

    ViewParams params_{};
    int32_t screen_w_ = 2400;
    int32_t screen_h_ = 1080;
    bool active_ = false;
    uint8_t active_slot_ = 1;
    int32_t tracking_id_ = 100;
    float cur_x_ = 1632.0f;
    float cur_y_ = 540.0f;
    uint64_t last_ts_ns_ = 0;
    float prev_vx_ = 0.0f;
    float prev_vy_ = 0.0f;
    uint32_t leapfrog_count_ = 0;
    OneEuroFilter filter_x_;
    OneEuroFilter filter_y_;
};

}

#endif
