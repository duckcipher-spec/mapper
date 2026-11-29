#include "input_engine.hpp"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <ctime>

namespace relic {

namespace {
constexpr uint16_t kEvKey = 0x01;
constexpr uint16_t kEvRel = 0x02;
constexpr uint16_t kRelX = 0x00;
constexpr uint16_t kRelY = 0x01;
constexpr uint16_t kRelWheel = 0x08;
constexpr int32_t kMouseWheelUpKey = 0x120;
constexpr int32_t kMouseWheelDownKey = 0x121;
constexpr uint16_t kBtnLeft = 0x110;
constexpr uint8_t kUiTouchSlot = 0;
constexpr uint8_t kJoystickSlot = 3;
constexpr uint8_t kMinClickSlot = 4;
constexpr uint8_t kMaxClickSlot = 31;

constexpr uint8_t sanitize_click_slot(uint8_t slot) noexcept {
    if ((slot >= kMinClickSlot && slot <= 10) || (slot >= 16 && slot <= kMaxClickSlot)) {
        return slot;
    }
    return kMinClickSlot;
}
constexpr uint8_t kMinMacroSlot = 11;
constexpr uint8_t kMaxMacroSlot = 14;
constexpr uint8_t kTestInjectSlot = 15;

uint64_t now_monotonic_ns() noexcept {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<uint64_t>(ts.tv_sec) * 1000000000ULL + static_cast<uint64_t>(ts.tv_nsec);
}
}

float InputEngine::compute_pixels_per_count(int32_t display_dpi, int32_t mouse_cpi, float cursor_speed) noexcept {
    const float clamped_dpi = static_cast<float>(std::clamp(display_dpi, 120, 800));
    const float clamped_cpi = static_cast<float>(std::clamp(mouse_cpi, 200, 16000));
    const float clamped_speed = std::clamp(cursor_speed, 0.1f, 5.0f);
    return (clamped_dpi / clamped_cpi) * clamped_speed;
}

InputEngine::InputEngine() noexcept : macro_scheduler_(macro_ring_) {}

InputEngine::~InputEngine() {
    detach_shared_rings();
    macro_scheduler_.stop();
}

void InputEngine::publish_cursor_state() noexcept {
    atomic_cursor_x_.store(cursor_x_, std::memory_order_release);
    atomic_cursor_y_.store(cursor_y_, std::memory_order_release);
    atomic_cursor_visible_.store(cursor_visible_, std::memory_order_release);
    atomic_mode_.store(static_cast<int32_t>(mode_), std::memory_order_release);
}

void InputEngine::configure_display(int32_t width, int32_t height, int32_t display_dpi, int32_t mouse_cpi) noexcept {
    screen_w_ = std::max(320, width);
    screen_h_ = std::max(240, height);
    display_dpi_ = std::clamp(display_dpi, 120, 800);
    mouse_cpi_ = std::clamp(mouse_cpi, 200, 16000);
    cursor_x_ = static_cast<float>(screen_w_) * 0.5f;
    cursor_y_ = static_cast<float>(screen_h_) * 0.5f;
    apply_effective_view_params();
    publish_cursor_state();
}

void InputEngine::update_display_geometry(int32_t width, int32_t height, int32_t display_dpi, uint64_t now_ns) noexcept {
    const int32_t new_w = std::max(320, width);
    const int32_t new_h = std::max(240, height);
    const int32_t new_dpi = std::clamp(display_dpi, 120, 800);
    const uint64_t ts = now_ns > 0 ? now_ns : now_monotonic_ns();

    const float old_w = static_cast<float>(std::max(1, screen_w_));
    const float old_h = static_cast<float>(std::max(1, screen_h_));
    const float cur_x_norm = std::clamp(cursor_x_ / old_w, 0.0f, 1.0f);
    const float cur_y_norm = std::clamp(cursor_y_ / old_h, 0.0f, 1.0f);

    if (ui_touch_down_) {
        ui_touch_down_ = false;
        RelicTouchCommand up{};
        up.timestamp_ns = ts;
        up.slot = kUiTouchSlot;
        up.action = RELIC_TOUCH_UP;
        up.tracking_id = -1;
        emit_command(up);
    }
    if (view_engine_.is_active()) {
        TouchEmitBatch batch{};
        view_engine_.set_active(false, ts, batch);
        for (uint32_t i = 0; i < batch.count; ++i) {
            emit_command(batch.commands[i]);
        }
    }
    macro_scheduler_.deactivate_all();
    release_all_game_touches(ts);

    RelicTouchCommand rel_all{};
    rel_all.timestamp_ns = ts;
    rel_all.action = RELIC_TOUCH_RELEASE_ALL;
    emit_command(rel_all);
    emit_sync(ts);

    screen_w_ = new_w;
    screen_h_ = new_h;
    display_dpi_ = new_dpi;
    cursor_x_ = std::clamp(cur_x_norm * static_cast<float>(screen_w_), 0.0f, static_cast<float>(screen_w_ - 1));
    cursor_y_ = std::clamp(cur_y_norm * static_cast<float>(screen_h_), 0.0f, static_cast<float>(screen_h_ - 1));

    for (std::size_t i = 0; i < node_count_; ++i) {
        const auto& node = nodes_[i];
        if (node.kind == NodeKind::kMacro) {
            const int32_t px = static_cast<int32_t>(std::lround(node.x_norm * static_cast<float>(screen_w_)));
            const int32_t py = static_cast<int32_t>(std::lround(node.y_norm * static_cast<float>(screen_h_)));
            macro_scheduler_.configure_channel(node.macro_channel, node.slot, px, py, node.macro_interval_ms);
        }
    }
    apply_effective_view_params();
    publish_cursor_state();
}

void InputEngine::set_cursor_speed(float multiplier) noexcept {
    cursor_speed_ = std::clamp(multiplier, 0.1f, 5.0f);
}

void InputEngine::set_overlay_panel_rect(const OverlayRect& rect) noexcept {
    overlay_rect_ = rect;
}

void InputEngine::set_handle_rect(const OverlayRect& rect) noexcept {
    handle_rect_ = rect;
}

void InputEngine::apply_effective_view_params() noexcept {
    ViewParams effective = view_params_;
    if (joystick_index_ >= 0 && static_cast<std::size_t>(joystick_index_) < node_count_) {
        const auto& joy = nodes_[static_cast<std::size_t>(joystick_index_)];
        const float joy_right_edge = std::clamp(joy.x_norm + joy.radius_norm + 0.06f, 0.20f, 0.55f);
        effective.joystick_exclusion_x = std::max(effective.joystick_exclusion_x, joy_right_edge);
    }
    view_engine_.configure(effective, screen_w_, screen_h_);
}

void InputEngine::configure_view(const ViewParams& params, int32_t edit_g_key) noexcept {
    edit_g_key_ = edit_g_key;
    view_params_ = params;
    apply_effective_view_params();
}

void InputEngine::clear_nodes() noexcept {
    macro_scheduler_.deactivate_all();
    node_count_ = 0;
    joystick_index_ = -1;
    typing_toggle_key_ = 0;
    joy_up_ = false;
    joy_down_ = false;
    joy_left_ = false;
    joy_right_ = false;
    joy_finger_down_ = false;
}

bool InputEngine::add_node(const MappedNode& node) noexcept {
    if (node_count_ >= kMaxNodes) {
        return false;
    }
    MappedNode copy = node;
    if (copy.kind == NodeKind::kJoystick) {
        if (joystick_index_ >= 0) {
            return false;
        }
        copy.slot = kJoystickSlot;
        joystick_index_ = static_cast<int32_t>(node_count_);
    } else if (copy.kind == NodeKind::kTypingMode) {
        typing_toggle_key_ = copy.key_code;
    } else if (copy.kind == NodeKind::kClick) {
        copy.slot = sanitize_click_slot(copy.slot);
    } else if (copy.kind == NodeKind::kMacro) {
        copy.slot = std::clamp<uint8_t>(copy.slot, kMinMacroSlot, kMaxMacroSlot);
        const int32_t px = static_cast<int32_t>(std::lround(copy.x_norm * static_cast<float>(screen_w_)));
        const int32_t py = static_cast<int32_t>(std::lround(copy.y_norm * static_cast<float>(screen_h_)));
        macro_scheduler_.configure_channel(copy.macro_channel, copy.slot, px, py, copy.macro_interval_ms);
    }
    nodes_[node_count_++] = copy;
    if (copy.kind == NodeKind::kJoystick) {
        apply_effective_view_params();
    }
    return true;
}

void InputEngine::sync_mapping_table(const MappedNode* table, std::size_t count, uint64_t now_ns) noexcept {
    const std::size_t clamped = std::min(count, kMaxNodes);
    const uint64_t ts = now_ns > 0 ? now_ns : now_monotonic_ns();
    std::array<MappedNode, kMaxNodes> next{};
    std::size_t next_count = 0;
    int32_t next_joystick_idx = -1;
    int32_t next_typing_key = 0;
    bool any_released = false;

    for (std::size_t old_i = 0; old_i < node_count_; ++old_i) {
        const auto& old_node = nodes_[old_i];
        bool still_present = false;
        for (std::size_t new_i = 0; new_i < clamped; ++new_i) {
            if (table != nullptr && table[new_i].kind == old_node.kind && table[new_i].slot == old_node.slot) {
                still_present = true;
                break;
            }
        }
        if (!still_present && old_node.kind == NodeKind::kClick && old_node.pressed) {
            RelicTouchCommand up{};
            up.timestamp_ns = ts;
            up.slot = old_node.slot;
            up.action = RELIC_TOUCH_UP;
            up.tracking_id = -1;
            up.x_abs = static_cast<int32_t>(std::lround(old_node.x_norm * static_cast<float>(screen_w_)));
            up.y_abs = static_cast<int32_t>(std::lround(old_node.y_norm * static_cast<float>(screen_h_)));
            emit_command(up);
            any_released = true;
        }
        if (!still_present && old_node.kind == NodeKind::kMacro) {
            macro_scheduler_.set_channel_active(old_node.macro_channel, false);
        }
    }

    for (std::size_t i = 0; i < clamped && table != nullptr; ++i) {
        MappedNode copy = table[i];
        if (copy.kind == NodeKind::kJoystick) {
            if (next_joystick_idx >= 0) {
                continue;
            }
            copy.slot = kJoystickSlot;
            next_joystick_idx = static_cast<int32_t>(next_count);
        } else if (copy.kind == NodeKind::kTypingMode) {
            next_typing_key = copy.key_code;
        } else if (copy.kind == NodeKind::kClick) {
            copy.slot = sanitize_click_slot(copy.slot);
            for (std::size_t old_i = 0; old_i < node_count_; ++old_i) {
                const auto& old_node = nodes_[old_i];
                if (old_node.kind == NodeKind::kClick && old_node.slot == copy.slot && old_node.key_code == copy.key_code) {
                    copy.pressed = old_node.pressed;
                    copy.tracking_id = old_node.tracking_id;
                    break;
                }
            }
        } else if (copy.kind == NodeKind::kMacro) {
            copy.slot = std::clamp<uint8_t>(copy.slot, kMinMacroSlot, kMaxMacroSlot);
            const int32_t px = static_cast<int32_t>(std::lround(copy.x_norm * static_cast<float>(screen_w_)));
            const int32_t py = static_cast<int32_t>(std::lround(copy.y_norm * static_cast<float>(screen_h_)));
            macro_scheduler_.configure_channel(copy.macro_channel, copy.slot, px, py, copy.macro_interval_ms);
        }
        next[next_count++] = copy;
    }

    if (next_joystick_idx < 0 && joy_finger_down_) {
        joy_finger_down_ = false;
        joy_up_ = false;
        joy_down_ = false;
        joy_left_ = false;
        joy_right_ = false;
        RelicTouchCommand up{};
        up.timestamp_ns = ts;
        up.slot = kJoystickSlot;
        up.action = RELIC_TOUCH_UP;
        up.tracking_id = -1;
        emit_command(up);
        any_released = true;
    }

    if (any_released) {
        emit_sync(ts);
    }

    nodes_ = next;
    node_count_ = next_count;
    joystick_index_ = next_joystick_idx;
    typing_toggle_key_ = next_typing_key;
    apply_effective_view_params();
}

void InputEngine::set_key_capture_enabled(bool enabled) noexcept {
    if (enabled) {
        captured_key_code_.store(0, std::memory_order_release);
    }
    key_capture_active_.store(enabled, std::memory_order_release);
}

int32_t InputEngine::consume_captured_key() noexcept {
    return captured_key_code_.exchange(0, std::memory_order_acq_rel);
}

void InputEngine::release_all_game_touches(uint64_t now_ns) noexcept {
    bool emitted = false;
    if (joy_finger_down_) {
        joy_finger_down_ = false;
        joy_up_ = false;
        joy_down_ = false;
        joy_left_ = false;
        joy_right_ = false;
        RelicTouchCommand up{};
        up.timestamp_ns = now_ns;
        up.slot = kJoystickSlot;
        up.action = RELIC_TOUCH_UP;
        up.tracking_id = -1;
        emit_command(up);
        emitted = true;
    }
    for (std::size_t i = 0; i < node_count_; ++i) {
        auto& node = nodes_[i];
        if (node.kind == NodeKind::kClick && node.pressed) {
            node.pressed = false;
            RelicTouchCommand up{};
            up.timestamp_ns = now_ns;
            up.slot = node.slot;
            up.action = RELIC_TOUCH_UP;
            up.tracking_id = -1;
            up.x_abs = static_cast<int32_t>(std::lround(node.x_norm * static_cast<float>(screen_w_)));
            up.y_abs = static_cast<int32_t>(std::lround(node.y_norm * static_cast<float>(screen_h_)));
            emit_command(up);
            emitted = true;
        }
    }
    if (emitted) {
        emit_sync(now_ns);
    }
}

bool InputEngine::attach_shared_rings(int inbound_fd, int outbound_fd) {
    detach_shared_rings();
    if (!inbound_shm_.attach(inbound_fd) || !outbound_shm_.attach(outbound_fd)) {
        inbound_shm_.detach();
        outbound_shm_.detach();
        return false;
    }
    engine_running_.store(true, std::memory_order_release);
    engine_thread_ = std::thread(&InputEngine::engine_worker_loop, this);
    return true;
}

void InputEngine::detach_shared_rings() {
    engine_running_.store(false, std::memory_order_release);
    if (engine_thread_.joinable()) {
        engine_thread_.join();
    }
    inbound_shm_.detach();
    outbound_shm_.detach();
}

void InputEngine::engine_worker_loop() noexcept {
    uint64_t window_start_ns = now_monotonic_ns();
    uint32_t window_count = 0;

    while (engine_running_.load(std::memory_order_acquire)) {
        bool drained = false;
        RelicRawInputEvent raw{};
        while (inbound_shm_.try_pop(raw)) {
            drained = true;
            const uint64_t now_ns = now_monotonic_ns();
            if (raw.timestamp_ns > 0 && now_ns >= raw.timestamp_ns) {
                const uint64_t ring_us = (now_ns - raw.timestamp_ns) / 1000ULL;
                ring_latency_us_.store(static_cast<uint32_t>(std::min<uint64_t>(ring_us, 1000000ULL)), std::memory_order_relaxed);
            }
            process_raw_event(raw);
            ++window_count;
        }
        drain_macro_commands();

        const uint64_t now_ns = now_monotonic_ns();
        if (now_ns - window_start_ns >= 1000000000ULL) {
            events_per_sec_.store(window_count, std::memory_order_relaxed);
            window_count = 0;
            window_start_ns = now_ns;
        }
        if (!drained) {
            std::this_thread::sleep_for(std::chrono::microseconds(250));
        }
    }
}

void InputEngine::start_macro_thread() {
    macro_scheduler_.start();
}

void InputEngine::stop_macro_thread() {
    macro_scheduler_.stop();
}

void InputEngine::set_mode(RelicDaemonMode mode, uint64_t now_ns) noexcept {
    if (mode_ == mode) {
        return;
    }
    if (ui_touch_down_) {
        ui_touch_down_ = false;
        RelicTouchCommand up{};
        up.timestamp_ns = now_ns;
        up.slot = kUiTouchSlot;
        up.action = RELIC_TOUCH_UP;
        up.tracking_id = -1;
        up.x_abs = static_cast<int32_t>(std::lround(cursor_x_));
        up.y_abs = static_cast<int32_t>(std::lround(cursor_y_));
        emit_command(up);
        emit_sync(now_ns);
    }
    if (mode_ == RELIC_MODE_GAME && view_engine_.is_active()) {
        TouchEmitBatch batch{};
        view_engine_.set_active(false, now_ns, batch);
        for (uint32_t i = 0; i < batch.count; ++i) {
            emit_command(batch.commands[i]);
        }
        emit_sync(now_ns);
    }
    if (mode != RELIC_MODE_GAME) {
        macro_scheduler_.deactivate_all();
        release_all_game_touches(now_ns);
    }
    mode_ = mode;
    cursor_visible_ = (mode_ == RELIC_MODE_UI);
    publish_cursor_state();
}

void InputEngine::toggle_edit_g(uint64_t now_ns) noexcept {
    if (mode_ == RELIC_MODE_TYPING) {
        return;
    }
    if (cursor_visible_) {
        set_mode(RELIC_MODE_GAME, now_ns);
        TouchEmitBatch batch{};
        view_engine_.set_active(true, now_ns, batch);
        for (uint32_t i = 0; i < batch.count; ++i) {
            emit_command(batch.commands[i]);
        }
        emit_sync(now_ns);
    } else {
        set_mode(RELIC_MODE_UI, now_ns);
        cursor_x_ = std::clamp(
            view_params_.edit_g_hidden_offset * static_cast<float>(screen_w_),
            0.0f,
            static_cast<float>(screen_w_ - 1)
        );
        cursor_y_ = static_cast<float>(screen_h_) * 0.5f;
        publish_cursor_state();
    }
}

bool InputEngine::is_point_in_rect(const OverlayRect& rect) const noexcept {
    if (!rect.visible) {
        return false;
    }
    return cursor_x_ >= rect.left && cursor_x_ <= rect.right &&
           cursor_y_ >= rect.top && cursor_y_ <= rect.bottom;
}

bool InputEngine::is_cursor_over_menu() const noexcept {
    return is_point_in_rect(overlay_rect_) || is_point_in_rect(handle_rect_);
}

void InputEngine::emit_command(const RelicTouchCommand& cmd) noexcept {
    if (outbound_shm_.is_attached()) {
        outbound_shm_.try_push(cmd);
    }
    out_ring_.try_push(cmd);
}

void InputEngine::emit_sync(uint64_t now_ns) noexcept {
    RelicTouchCommand sync{};
    sync.timestamp_ns = now_ns;
    sync.action = RELIC_TOUCH_SYNC_BATCH;
    emit_command(sync);
}

bool InputEngine::inject_test_tap(int32_t x_abs, int32_t y_abs) noexcept {
    const int32_t cx = std::clamp(x_abs, 0, screen_w_ - 1);
    const int32_t cy = std::clamp(y_abs, 0, screen_h_ - 1);
    const uint64_t t0 = now_monotonic_ns();
    RelicTouchCommand down{};
    down.timestamp_ns = t0;
    down.slot = kTestInjectSlot;
    down.action = RELIC_TOUCH_DOWN;
    down.tracking_id = 65000;
    down.x_abs = cx;
    down.y_abs = cy;
    emit_command(down);
    emit_sync(t0);

    const uint64_t t1 = t0 + 35000000ULL;
    RelicTouchCommand up{};
    up.timestamp_ns = t1;
    up.slot = kTestInjectSlot;
    up.action = RELIC_TOUCH_UP;
    up.tracking_id = -1;
    up.x_abs = cx;
    up.y_abs = cy;
    emit_command(up);
    emit_sync(t1);
    return true;
}

void InputEngine::handle_ui_button(int32_t code, int32_t value, uint64_t now_ns) noexcept {
    if (code != static_cast<int32_t>(kBtnLeft)) {
        return;
    }
    if (value == 1 && !ui_touch_down_) {
        ui_touch_down_ = true;
        ++ui_tracking_id_;
        RelicTouchCommand down{};
        down.timestamp_ns = now_ns;
        down.slot = kUiTouchSlot;
        down.action = RELIC_TOUCH_DOWN;
        down.tracking_id = ui_tracking_id_;
        down.x_abs = static_cast<int32_t>(std::lround(cursor_x_));
        down.y_abs = static_cast<int32_t>(std::lround(cursor_y_));
        emit_command(down);
        emit_sync(now_ns);
    } else if (value == 0 && ui_touch_down_) {
        ui_touch_down_ = false;
        RelicTouchCommand up{};
        up.timestamp_ns = now_ns;
        up.slot = kUiTouchSlot;
        up.action = RELIC_TOUCH_UP;
        up.tracking_id = -1;
        up.x_abs = static_cast<int32_t>(std::lround(cursor_x_));
        up.y_abs = static_cast<int32_t>(std::lround(cursor_y_));
        emit_command(up);
        emit_sync(now_ns);
    }
}

void InputEngine::set_advanced_modifiers(
    int32_t ads_key,
    float ads_mult,
    float y_boost,
    int32_t walk_key,
    float walk_ratio
) noexcept {
    ads_key_code_ = ads_key;
    ads_mult_ = std::clamp(ads_mult, 0.1f, 2.0f);
    y_drag_boost_ = std::clamp(y_boost, 0.5f, 3.0f);
    silent_walk_key_ = walk_key;
    silent_walk_ratio_ = std::clamp(walk_ratio, 0.2f, 0.9f);
}

void InputEngine::inject_touch_action(
    uint8_t slot,
    uint8_t action,
    int32_t tracking_id,
    int32_t x_abs,
    int32_t y_abs
) noexcept {
    const uint64_t now_ns = now_monotonic_ns();
    RelicTouchCommand cmd{};
    cmd.timestamp_ns = now_ns;
    cmd.slot = slot;
    cmd.action = action;
    cmd.tracking_id = tracking_id;
    cmd.x_abs = std::clamp(x_abs, 0, std::max(0, screen_w_ - 1));
    cmd.y_abs = std::clamp(y_abs, 0, std::max(0, screen_h_ - 1));
    emit_command(cmd);
    emit_sync(now_ns);
}

void InputEngine::update_joystick(uint64_t now_ns) noexcept {
    if (joystick_index_ < 0 || static_cast<std::size_t>(joystick_index_) >= node_count_) {
        return;
    }
    const auto& joy = nodes_[static_cast<std::size_t>(joystick_index_)];
    float dir_x = 0.0f;
    float dir_y = 0.0f;
    if (joy_left_) dir_x -= 1.0f;
    if (joy_right_) dir_x += 1.0f;
    if (joy_up_) dir_y -= 1.0f;
    if (joy_down_) dir_y += 1.0f;

    const float center_x = joy.x_norm * static_cast<float>(screen_w_);
    const float center_y = joy.y_norm * static_cast<float>(screen_h_);
    const float base_radius_px = joy.radius_norm * static_cast<float>(std::min(screen_w_, screen_h_));
    const float radius_px = silent_walk_active_ ? (base_radius_px * silent_walk_ratio_) : base_radius_px;

    const float mag = std::hypot(dir_x, dir_y);
    if (mag < 0.01f) {
        if (joy_finger_down_) {
            joy_finger_down_ = false;
            RelicTouchCommand up{};
            up.timestamp_ns = now_ns;
            up.slot = joy.slot;
            up.action = RELIC_TOUCH_UP;
            up.tracking_id = -1;
            up.x_abs = static_cast<int32_t>(std::lround(center_x));
            up.y_abs = static_cast<int32_t>(std::lround(center_y));
            emit_command(up);
            emit_sync(now_ns);
        }
        return;
    }

    const float nx = dir_x / mag;
    const float ny = dir_y / mag;
    const int32_t target_x = static_cast<int32_t>(std::lround(center_x + nx * radius_px));
    const int32_t target_y = static_cast<int32_t>(std::lround(center_y + ny * radius_px));

    if (!joy_finger_down_) {
        joy_finger_down_ = true;
        ++joy_tracking_id_;
        RelicTouchCommand down{};
        down.timestamp_ns = now_ns;
        down.slot = joy.slot;
        down.action = RELIC_TOUCH_DOWN;
        down.tracking_id = joy_tracking_id_;
        down.x_abs = static_cast<int32_t>(std::lround(center_x));
        down.y_abs = static_cast<int32_t>(std::lround(center_y));
        emit_command(down);
    }

    RelicTouchCommand move{};
    move.timestamp_ns = now_ns;
    move.slot = joy.slot;
    move.action = RELIC_TOUCH_MOVE;
    move.tracking_id = joy_tracking_id_;
    move.x_abs = target_x;
    move.y_abs = target_y;
    emit_command(move);
    emit_sync(now_ns);
}

void InputEngine::drain_macro_commands() noexcept {
    RelicTouchCommand cmd{};
    bool any = false;
    uint64_t last_ts = 0;
    while (macro_ring_.try_pop(cmd)) {
        emit_command(cmd);
        last_ts = cmd.timestamp_ns;
        any = true;
    }
    if (any) {
        emit_sync(last_ts);
    }
}

void InputEngine::step_macros_for_test(uint64_t now_ns) noexcept {
    macro_scheduler_.step_at(now_ns);
    drain_macro_commands();
}

void InputEngine::process_raw_event(const RelicRawInputEvent& ev) noexcept {
    const uint64_t now_ns = ev.timestamp_ns > 0 ? ev.timestamp_ns : now_monotonic_ns();
    if (ev.device_cpi >= 200) {
        mouse_cpi_ = static_cast<int32_t>(ev.device_cpi);
    }

    if (ev.ev_type == kEvKey && ev.value == 1) {
        if (key_capture_active_.load(std::memory_order_acquire)) {
            captured_key_code_.store(static_cast<int32_t>(ev.code), std::memory_order_release);
            key_capture_active_.store(false, std::memory_order_release);
            processed_events_.fetch_add(1, std::memory_order_relaxed);
            return;
        }
        if (typing_toggle_key_ != 0 && static_cast<int32_t>(ev.code) == typing_toggle_key_) {
            if (mode_ == RELIC_MODE_TYPING) {
                set_mode(mode_before_typing_, now_ns);
            } else {
                mode_before_typing_ = mode_;
                set_mode(RELIC_MODE_TYPING, now_ns);
            }
            processed_events_.fetch_add(1, std::memory_order_relaxed);
            return;
        }
        if (edit_g_key_ != 0 && static_cast<int32_t>(ev.code) == edit_g_key_) {
            toggle_edit_g(now_ns);
            processed_events_.fetch_add(1, std::memory_order_relaxed);
            return;
        }
    }

    if (mode_ == RELIC_MODE_TYPING) {
        if (ev.ev_type == kEvKey) {
            RelicTouchCommand pass{};
            pass.timestamp_ns = now_ns;
            pass.action = RELIC_KEY_PASSTHROUGH;
            pass.x_abs = static_cast<int32_t>(ev.code);
            pass.y_abs = ev.value;
            emit_command(pass);
            emit_sync(now_ns);
        }
        processed_events_.fetch_add(1, std::memory_order_relaxed);
        return;
    }

    if (ev.ev_type == kEvRel) {
        if (ev.code == kRelWheel && ev.value != 0 && mode_ == RELIC_MODE_GAME && !is_cursor_over_menu()) {
            const int32_t wheel_key = (ev.value > 0) ? kMouseWheelUpKey : kMouseWheelDownKey;
            for (std::size_t i = 0; i < node_count_; ++i) {
                const auto& node = nodes_[i];
                if (node.kind == NodeKind::kClick && node.key_code == wheel_key) {
                    const int32_t px = static_cast<int32_t>(std::lround(node.x_norm * static_cast<float>(screen_w_)));
                    const int32_t py = static_cast<int32_t>(std::lround(node.y_norm * static_cast<float>(screen_h_)));
                    RelicTouchCommand down{};
                    down.timestamp_ns = now_ns;
                    down.slot = node.slot;
                    down.action = RELIC_TOUCH_DOWN;
                    down.tracking_id = 700 + static_cast<int32_t>(i);
                    down.x_abs = px;
                    down.y_abs = py;
                    emit_command(down);
                    emit_sync(now_ns);
                    RelicTouchCommand up{};
                    up.timestamp_ns = now_ns + 12000000ULL;
                    up.slot = node.slot;
                    up.action = RELIC_TOUCH_UP;
                    up.tracking_id = -1;
                    up.x_abs = px;
                    up.y_abs = py;
                    emit_command(up);
                    emit_sync(up.timestamp_ns);
                }
            }
            processed_events_.fetch_add(1, std::memory_order_relaxed);
            return;
        }
        const float px_per_count = compute_pixels_per_count(display_dpi_, mouse_cpi_, cursor_speed_);
        const float raw_dx = (ev.code == kRelX) ? static_cast<float>(ev.value) : 0.0f;
        const float raw_dy = (ev.code == kRelY) ? static_cast<float>(ev.value) : 0.0f;

        if (mode_ == RELIC_MODE_GAME && !is_cursor_over_menu()) {
            const float ads_scale = ads_active_ ? ads_mult_ : 1.0f;
            TouchEmitBatch batch{};
            view_engine_.process_delta(raw_dx * ads_scale, raw_dy * ads_scale * y_drag_boost_, now_ns, batch);
            for (uint32_t i = 0; i < batch.count; ++i) {
                emit_command(batch.commands[i]);
            }
            if (batch.count > 0) {
                emit_sync(now_ns);
            }
        } else {
            cursor_x_ = std::clamp(cursor_x_ + raw_dx * px_per_count, 0.0f, static_cast<float>(screen_w_ - 1));
            cursor_y_ = std::clamp(cursor_y_ + raw_dy * px_per_count, 0.0f, static_cast<float>(screen_h_ - 1));
            publish_cursor_state();
            if (ui_touch_down_) {
                RelicTouchCommand move{};
                move.timestamp_ns = now_ns;
                move.slot = kUiTouchSlot;
                move.action = RELIC_TOUCH_MOVE;
                move.tracking_id = ui_tracking_id_;
                move.x_abs = static_cast<int32_t>(std::lround(cursor_x_));
                move.y_abs = static_cast<int32_t>(std::lround(cursor_y_));
                emit_command(move);
                emit_sync(now_ns);
            }
        }
    } else if (ev.ev_type == kEvKey) {
        if (mode_ == RELIC_MODE_UI || is_cursor_over_menu()) {
            handle_ui_button(static_cast<int32_t>(ev.code), ev.value, now_ns);
        } else {
            const int32_t code = static_cast<int32_t>(ev.code);
            const bool is_down = (ev.value != 0);
            if (ads_key_code_ != 0 && code == ads_key_code_) {
                ads_active_ = is_down;
            }
            if (silent_walk_key_ != 0 && code == silent_walk_key_) {
                silent_walk_active_ = is_down;
                update_joystick(now_ns);
            }
            if (joystick_index_ >= 0) {
                const auto& joy = nodes_[static_cast<std::size_t>(joystick_index_)];
                bool joy_changed = false;
                if (code == joy.key_up) { joy_up_ = is_down; joy_changed = true; }
                else if (code == joy.key_down) { joy_down_ = is_down; joy_changed = true; }
                else if (code == joy.key_left) { joy_left_ = is_down; joy_changed = true; }
                else if (code == joy.key_right) { joy_right_ = is_down; joy_changed = true; }
                if (joy_changed) {
                    update_joystick(now_ns);
                }
            }
            for (std::size_t i = 0; i < node_count_; ++i) {
                auto& node = nodes_[i];
                if (node.kind == NodeKind::kClick && node.key_code == code) {
                    const int32_t px = static_cast<int32_t>(std::lround(node.x_norm * static_cast<float>(screen_w_)));
                    const int32_t py = static_cast<int32_t>(std::lround(node.y_norm * static_cast<float>(screen_h_)));
                    if (ev.value == 1 && !node.pressed) {
                        node.pressed = true;
                        ++node.tracking_id;
                        RelicTouchCommand down{};
                        down.timestamp_ns = now_ns;
                        down.slot = node.slot;
                        down.action = RELIC_TOUCH_DOWN;
                        down.tracking_id = node.tracking_id;
                        down.x_abs = px;
                        down.y_abs = py;
                        emit_command(down);
                        emit_sync(now_ns);
                    } else if (ev.value == 0 && node.pressed) {
                        node.pressed = false;
                        RelicTouchCommand up{};
                        up.timestamp_ns = now_ns;
                        up.slot = node.slot;
                        up.action = RELIC_TOUCH_UP;
                        up.tracking_id = -1;
                        up.x_abs = px;
                        up.y_abs = py;
                        emit_command(up);
                        emit_sync(now_ns);
                    }
                } else if (node.kind == NodeKind::kMacro && node.key_code == code) {
                    macro_scheduler_.set_channel_active(node.macro_channel, is_down);
                }
            }
        }
    }

    drain_macro_commands();
    const uint64_t end_ns = now_monotonic_ns();
    if (end_ns >= now_ns) {
        last_latency_us_.store((end_ns - now_ns) / 1000ULL, std::memory_order_relaxed);
    }
    processed_events_.fetch_add(1, std::memory_order_relaxed);
}

bool InputEngine::pop_touch_command(RelicTouchCommand& out) noexcept {
    drain_macro_commands();
    return out_ring_.try_pop(out);
}

void InputEngine::read_cursor_state(float& x, float& y, bool& visible, RelicDaemonMode& mode) const noexcept {
    x = atomic_cursor_x_.load(std::memory_order_acquire);
    y = atomic_cursor_y_.load(std::memory_order_acquire);
    visible = atomic_cursor_visible_.load(std::memory_order_acquire);
    mode = static_cast<RelicDaemonMode>(atomic_mode_.load(std::memory_order_acquire));
}

EngineStats InputEngine::snapshot_stats() const noexcept {
    EngineStats stats{};
    stats.last_input_latency_us = last_latency_us_.load(std::memory_order_relaxed);
    stats.processed_events = processed_events_.load(std::memory_order_relaxed);
    stats.events_per_sec = events_per_sec_.load(std::memory_order_relaxed);
    stats.ring_latency_us = ring_latency_us_.load(std::memory_order_relaxed);
    read_cursor_state(stats.cursor_x, stats.cursor_y, stats.cursor_visible, stats.mode);
    return stats;
}

}
