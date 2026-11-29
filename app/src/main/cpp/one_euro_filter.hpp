#ifndef RELIC_ONE_EURO_FILTER_HPP
#define RELIC_ONE_EURO_FILTER_HPP

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace relic {

class LowPassFilter {
public:
    LowPassFilter() noexcept : initialized_(false), y_(0.0f), s_(0.0f) {}

    float filter(float value, float alpha) noexcept {
        const float clamped = std::clamp(alpha, 0.001f, 1.0f);
        if (!initialized_) {
            initialized_ = true;
            y_ = value;
            s_ = value;
            return value;
        }
        s_ = clamped * value + (1.0f - clamped) * s_;
        y_ = value;
        return s_;
    }

    float last_raw() const noexcept { return y_; }
    bool initialized() const noexcept { return initialized_; }

    void reset() noexcept {
        initialized_ = false;
        y_ = 0.0f;
        s_ = 0.0f;
    }

private:
    bool initialized_;
    float y_;
    float s_;
};

class OneEuroFilter {
public:
    OneEuroFilter(float min_cutoff = 1.2f, float beta = 0.015f, float d_cutoff = 1.0f) noexcept
        : min_cutoff_(min_cutoff), beta_(beta), d_cutoff_(d_cutoff) {}

    void configure(float min_cutoff, float beta, float d_cutoff = 1.0f) noexcept {
        min_cutoff_ = std::max(0.05f, min_cutoff);
        beta_ = std::max(0.0f, beta);
        d_cutoff_ = std::max(0.1f, d_cutoff);
    }

    float filter(float value, float dt_sec) noexcept {
        const float dt = std::clamp(dt_sec, 0.0005f, 0.1f);
        const float rate = 1.0f / dt;
        const float d_value = x_filter_.initialized() ? (value - x_filter_.last_raw()) * rate : 0.0f;
        const float ed_value = dx_filter_.filter(d_value, compute_alpha(d_cutoff_, dt));
        const float cutoff = min_cutoff_ + beta_ * std::fabs(ed_value);
        return x_filter_.filter(value, compute_alpha(cutoff, dt));
    }

    void reset() noexcept {
        x_filter_.reset();
        dx_filter_.reset();
    }

private:
    static float compute_alpha(float cutoff, float dt) noexcept {
        constexpr float kTwoPi = 6.28318530718f;
        const float tau = 1.0f / (kTwoPi * std::max(0.01f, cutoff));
        return 1.0f / (1.0f + tau / dt);
    }

    float min_cutoff_;
    float beta_;
    float d_cutoff_;
    LowPassFilter x_filter_;
    LowPassFilter dx_filter_;
};

}

#endif
