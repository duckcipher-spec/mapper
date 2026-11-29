#include "view_engine.hpp"
#include <algorithm>
#include <cmath>

namespace relic {

float ViewEngine::map_sensitivity_curve(float sensitivity_0_to_10) noexcept {
    const float s = std::clamp(sensitivity_0_to_10, 0.0f, 10.0f);
    return 0.08f + (0.14f * s) + (0.028f * s * s);
}

float ViewEngine::map_acceleration_gain(float acceleration, float speed_counts_per_sec) noexcept {
    const float clamped_accel = std::clamp(acceleration, 0.0f, 2.0f);
    if (clamped_accel <= 0.0001f) {
        return 1.0f;
    }
    const float speed_norm = std::clamp(speed_counts_per_sec / 1800.0f, 0.0f, 2.5f);
    return 1.0f + clamped_accel * std::pow(speed_norm, 1.35f);
}

ViewEngine::ViewEngine() noexcept = default;

float ViewEngine::min_bound_x() const noexcept {
    return std::max(
        params_.joystick_exclusion_x * static_cast<float>(screen_w_) + 28.0f,
        static_cast<float>(screen_w_) * 0.06f
    );
}

float ViewEngine::max_bound_x() const noexcept {
    return static_cast<float>(screen_w_) * 0.94f;
}

float ViewEngine::min_bound_y() const noexcept {
    return static_cast<float>(screen_h_) * 0.08f;
}

float ViewEngine::max_bound_y() const noexcept {
    return static_cast<float>(screen_h_) * 0.92f;
}

void ViewEngine::configure(const ViewParams& params, int32_t screen_w, int32_t screen_h) noexcept {
    params_ = params;
    screen_w_ = std::max(320, screen_w);
    screen_h_ = std::max(240, screen_h);
    params_.sensitivity_x = std::clamp(params_.sensitivity_x, 0.0f, 10.0f);
    params_.sensitivity_y = std::clamp(params_.sensitivity_y, 0.0f, 10.0f);
    params_.acceleration = std::clamp(params_.acceleration, 0.0f, 2.0f);
    params_.anti_jitter_min_cutoff = std::clamp(params_.anti_jitter_min_cutoff, 0.2f, 8.0f);
    params_.anti_jitter_beta = std::clamp(params_.anti_jitter_beta, 0.0f, 0.20f);
    params_.aim_assist_strength = std::clamp(params_.aim_assist_strength, 0.0f, 1.0f);
    params_.joystick_exclusion_x = std::clamp(params_.joystick_exclusion_x, 0.20f, 0.55f);
    params_.edit_g_hidden_offset = std::clamp(params_.edit_g_hidden_offset, 0.0f, 1.0f);
    params_.anchor_x = std::clamp(params_.anchor_x, params_.joystick_exclusion_x + 0.12f, 0.88f);
    params_.anchor_y = std::clamp(params_.anchor_y, 0.20f, 0.80f);
    filter_x_.configure(params_.anti_jitter_min_cutoff, params_.anti_jitter_beta);
    filter_y_.configure(params_.anti_jitter_min_cutoff, params_.anti_jitter_beta);
    if (!active_) {
        active_slot_ = params_.primary_slot;
        cur_x_ = params_.anchor_x * static_cast<float>(screen_w_);
        cur_y_ = params_.anchor_y * static_cast<float>(screen_h_);
    } else {
        cur_x_ = std::clamp(cur_x_, min_bound_x() + 1.0f, max_bound_x() - 1.0f);
        cur_y_ = std::clamp(cur_y_, min_bound_y() + 1.0f, max_bound_y() - 1.0f);
    }
}

void ViewEngine::set_active(bool active, uint64_t now_ns, TouchEmitBatch& out) noexcept {
    out.count = 0;
    if (active == active_) {
        return;
    }
    if (active) {
        active_ = true;
        active_slot_ = params_.primary_slot;
        cur_x_ = params_.anchor_x * static_cast<float>(screen_w_);
        cur_y_ = params_.anchor_y * static_cast<float>(screen_h_);
        last_ts_ns_ = now_ns;
        prev_vx_ = 0.0f;
        prev_vy_ = 0.0f;
        filter_x_.reset();
        filter_y_.reset();
        ++tracking_id_;
        RelicTouchCommand down{};
        down.timestamp_ns = now_ns;
        down.slot = active_slot_;
        down.action = RELIC_TOUCH_DOWN;
        down.tracking_id = tracking_id_;
        down.x_abs = static_cast<int32_t>(std::lround(cur_x_));
        down.y_abs = static_cast<int32_t>(std::lround(cur_y_));
        out.push(down);
    } else {
        active_ = false;
        RelicTouchCommand up{};
        up.timestamp_ns = now_ns;
        up.slot = active_slot_;
        up.action = RELIC_TOUCH_UP;
        up.tracking_id = -1;
        up.x_abs = static_cast<int32_t>(std::lround(cur_x_));
        up.y_abs = static_cast<int32_t>(std::lround(cur_y_));
        out.push(up);
        cur_x_ = params_.anchor_x * static_cast<float>(screen_w_);
        cur_y_ = params_.anchor_y * static_cast<float>(screen_h_);
        prev_vx_ = 0.0f;
        prev_vy_ = 0.0f;
        filter_x_.reset();
        filter_y_.reset();
    }
}

bool ViewEngine::needs_reanchor(float next_x, float next_y) const noexcept {
    return next_x <= min_bound_x() ||
           next_x >= max_bound_x() ||
           next_y <= min_bound_y() ||
           next_y >= max_bound_y();
}

void ViewEngine::perform_leapfrog(uint64_t now_ns, float delta_x, float delta_y, TouchEmitBatch& out) noexcept {
    const uint8_t old_slot = active_slot_;
    const uint8_t new_slot = (old_slot == params_.primary_slot) ? params_.leapfrog_slot : params_.primary_slot;
    const float anchor_px = params_.anchor_x * static_cast<float>(screen_w_);
    const float anchor_py = params_.anchor_y * static_cast<float>(screen_h_);
    ++tracking_id_;

    RelicTouchCommand new_down{};
    new_down.timestamp_ns = now_ns;
    new_down.slot = new_slot;
    new_down.action = RELIC_TOUCH_DOWN;
    new_down.tracking_id = tracking_id_;
    new_down.x_abs = static_cast<int32_t>(std::lround(anchor_px));
    new_down.y_abs = static_cast<int32_t>(std::lround(anchor_py));
    out.push(new_down);

    RelicTouchCommand old_up{};
    old_up.timestamp_ns = now_ns;
    old_up.slot = old_slot;
    old_up.action = RELIC_TOUCH_UP;
    old_up.tracking_id = -1;
    old_up.x_abs = static_cast<int32_t>(std::lround(cur_x_));
    old_up.y_abs = static_cast<int32_t>(std::lround(cur_y_));
    out.push(old_up);

    active_slot_ = new_slot;
    cur_x_ = std::clamp(anchor_px + delta_x, min_bound_x() + 1.0f, max_bound_x() - 1.0f);
    cur_y_ = std::clamp(anchor_py + delta_y, min_bound_y() + 1.0f, max_bound_y() - 1.0f);
    ++leapfrog_count_;

    RelicTouchCommand cont_move{};
    cont_move.timestamp_ns = now_ns;
    cont_move.slot = active_slot_;
    cont_move.action = RELIC_TOUCH_MOVE;
    cont_move.tracking_id = tracking_id_;
    cont_move.x_abs = static_cast<int32_t>(std::lround(cur_x_));
    cont_move.y_abs = static_cast<int32_t>(std::lround(cur_y_));
    out.push(cont_move);
}

void ViewEngine::process_delta(float raw_dx, float raw_dy, uint64_t now_ns, TouchEmitBatch& out) noexcept {
    out.count = 0;
    if (!active_) {
        set_active(true, now_ns, out);
    }

    float dt_sec = 0.008f;
    if (last_ts_ns_ > 0 && now_ns > last_ts_ns_) {
        dt_sec = static_cast<float>(now_ns - last_ts_ns_) * 1e-9f;
        dt_sec = std::clamp(dt_sec, 0.0005f, 0.05f);
    }
    last_ts_ns_ = now_ns;

    const float speed = std::hypot(raw_dx, raw_dy) / dt_sec;
    const float accel_gain = map_acceleration_gain(params_.acceleration, speed);

    const float scale_x = map_sensitivity_curve(params_.sensitivity_x) * accel_gain;
    const float scale_y = map_sensitivity_curve(params_.sensitivity_y) * accel_gain;

    float dx = raw_dx * scale_x;
    float dy = raw_dy * scale_y;

    if (params_.aim_pc_enabled) {
        const float mag = std::hypot(dx, dy);
        if (mag < 6.0f && mag > 0.05f) {
            const float precision = 0.72f + 0.28f * (mag / 6.0f);
            dx *= precision;
            dy *= precision;
        }
    }

    if (params_.aim_assist_strength > 0.01f) {
        const float abs_y = std::fabs(dy);
        const float abs_x = std::fabs(dx);
        if (abs_y < 4.5f && abs_x > 0.4f) {
            const float damp = 1.0f - (params_.aim_assist_strength * 0.34f);
            dy *= damp;
        }
    }

    dx = filter_x_.filter(dx, dt_sec);
    dy = filter_y_.filter(dy, dt_sec);

    if (params_.anti_stutter_enabled) {
        const float blend = 0.18f;
        dx = dx * (1.0f - blend) + prev_vx_ * blend;
        dy = dy * (1.0f - blend) + prev_vy_ * blend;
        const float max_step = static_cast<float>(std::min(screen_w_, screen_h_)) * 0.22f;
        const float step_mag = std::hypot(dx, dy);
        if (step_mag > max_step && step_mag > 0.001f) {
            const float ratio = max_step / step_mag;
            dx *= ratio;
            dy *= ratio;
        }
        prev_vx_ = dx;
        prev_vy_ = dy;
    }

    const float next_x = cur_x_ + dx;
    const float next_y = cur_y_ + dy;

    if (needs_reanchor(next_x, next_y)) {
        perform_leapfrog(now_ns, dx, dy, out);
        return;
    }

    cur_x_ = std::clamp(next_x, min_bound_x() + 1.0f, max_bound_x() - 1.0f);
    cur_y_ = std::clamp(next_y, min_bound_y() + 1.0f, max_bound_y() - 1.0f);

    RelicTouchCommand move{};
    move.timestamp_ns = now_ns;
    move.slot = active_slot_;
    move.action = RELIC_TOUCH_MOVE;
    move.tracking_id = tracking_id_;
    move.x_abs = static_cast<int32_t>(std::lround(cur_x_));
    move.y_abs = static_cast<int32_t>(std::lround(cur_y_));
    out.push(move);
}

}
