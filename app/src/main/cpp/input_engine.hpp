#ifndef RELIC_INPUT_ENGINE_HPP
#define RELIC_INPUT_ENGINE_HPP

#include <array>
#include <atomic>
#include <cstdint>
#include <thread>
#include "macro_scheduler.hpp"
#include "relic_protocol.h"
#include "shm_ring_view.hpp"
#include "spsc_ring.hpp"
#include "view_engine.hpp"

namespace relic {

enum class NodeKind : uint8_t {
    kNone = 0,
    kClick = 1,
    kMacro = 2,
    kJoystick = 3,
    kTypingMode = 4,
    kView = 5
};

struct MappedNode {
    NodeKind kind = NodeKind::kNone;
    int32_t key_code = 0;
    int32_t key_up = 0;
    int32_t key_down = 0;
    int32_t key_left = 0;
    int32_t key_right = 0;
    float x_norm = 0.5f;
    float y_norm = 0.5f;
    float radius_norm = 0.08f;
    uint32_t macro_interval_ms = 40;
    uint8_t slot = 0;
    uint8_t macro_channel = 0;
    bool pressed = false;
    int32_t tracking_id = 1000;
};

struct OverlayRect {
    float left = 0.0f;
    float top = 0.0f;
    float right = 0.0f;
    float bottom = 0.0f;
    bool visible = false;
};

struct EngineStats {
    uint64_t last_input_latency_us = 0;
    uint64_t processed_events = 0;
    uint32_t events_per_sec = 0;
    uint32_t ring_latency_us = 0;
    float cursor_x = 0.0f;
    float cursor_y = 0.0f;
    RelicDaemonMode mode = RELIC_MODE_UI;
    bool cursor_visible = true;
};

class InputEngine {
public:
    static constexpr std::size_t kMaxNodes = 32;

    static float compute_pixels_per_count(int32_t display_dpi, int32_t mouse_cpi, float cursor_speed) noexcept;

    InputEngine() noexcept;
    ~InputEngine();

    void configure_display(int32_t width, int32_t height, int32_t display_dpi, int32_t mouse_cpi) noexcept;
    void update_display_geometry(int32_t width, int32_t height, int32_t display_dpi, uint64_t now_ns) noexcept;
    void set_cursor_speed(float multiplier) noexcept;
    void set_overlay_panel_rect(const OverlayRect& rect) noexcept;
    void set_handle_rect(const OverlayRect& rect) noexcept;
    void configure_view(const ViewParams& params, int32_t edit_g_key) noexcept;

    void clear_nodes() noexcept;
    bool add_node(const MappedNode& node) noexcept;
    void sync_mapping_table(const MappedNode* table, std::size_t count, uint64_t now_ns) noexcept;

    void set_key_capture_enabled(bool enabled) noexcept;
    int32_t consume_captured_key() noexcept;

    void set_mode(RelicDaemonMode mode, uint64_t now_ns) noexcept;
    void toggle_edit_g(uint64_t now_ns) noexcept;

    void process_raw_event(const RelicRawInputEvent& ev) noexcept;
    bool pop_touch_command(RelicTouchCommand& out) noexcept;
    void drain_macro_commands() noexcept;
    void step_macros_for_test(uint64_t now_ns) noexcept;
    bool inject_test_tap(int32_t x_abs, int32_t y_abs) noexcept;

    bool attach_shared_rings(int inbound_fd, int outbound_fd);
    void detach_shared_rings();

    void start_macro_thread();
    void stop_macro_thread();

    void read_cursor_state(float& x, float& y, bool& visible, RelicDaemonMode& mode) const noexcept;
    EngineStats snapshot_stats() const noexcept;
    const ViewEngine& view_engine() const noexcept { return view_engine_; }
    void set_advanced_modifiers(int32_t ads_key, float ads_mult, float y_boost, int32_t walk_key, float walk_ratio) noexcept;
    void inject_touch_action(uint8_t slot, uint8_t action, int32_t tracking_id, int32_t x_abs, int32_t y_abs) noexcept;

private:
    void engine_worker_loop() noexcept;
    void publish_cursor_state() noexcept;
    void apply_effective_view_params() noexcept;
    void release_all_game_touches(uint64_t now_ns) noexcept;
    bool is_point_in_rect(const OverlayRect& rect) const noexcept;
    bool is_cursor_over_menu() const noexcept;
    void update_joystick(uint64_t now_ns) noexcept;
    void emit_command(const RelicTouchCommand& cmd) noexcept;
    void emit_sync(uint64_t now_ns) noexcept;
    void handle_ui_button(int32_t code, int32_t value, uint64_t now_ns) noexcept;

    int32_t screen_w_ = 2400;
    int32_t screen_h_ = 1080;
    int32_t display_dpi_ = 420;
    int32_t mouse_cpi_ = 800;
    float cursor_speed_ = 1.0f;

    float cursor_x_ = 1200.0f;
    float cursor_y_ = 540.0f;
    bool cursor_visible_ = true;
    bool ui_touch_down_ = false;
    int32_t ui_tracking_id_ = 9000;

    RelicDaemonMode mode_ = RELIC_MODE_UI;
    RelicDaemonMode mode_before_typing_ = RELIC_MODE_GAME;
    int32_t edit_g_key_ = 0;
    int32_t typing_toggle_key_ = 0;
    int32_t ads_key_code_ = 0x111;
    float ads_mult_ = 0.65f;
    float y_drag_boost_ = 1.0f;
    bool ads_active_ = false;
    int32_t silent_walk_key_ = 29;
    float silent_walk_ratio_ = 0.48f;
    bool silent_walk_active_ = false;

    OverlayRect overlay_rect_{};
    OverlayRect handle_rect_{};

    std::array<MappedNode, kMaxNodes> nodes_{};
    std::size_t node_count_ = 0;

    int32_t joystick_index_ = -1;
    bool joy_up_ = false;
    bool joy_down_ = false;
    bool joy_left_ = false;
    bool joy_right_ = false;
    bool joy_finger_down_ = false;
    int32_t joy_tracking_id_ = 200;

    ViewParams view_params_{};
    ViewEngine view_engine_{};
    SpscRingBuffer<RelicTouchCommand, RELIC_RING_CAPACITY> macro_ring_{};
    SpscRingBuffer<RelicTouchCommand, RELIC_RING_CAPACITY> out_ring_{};
    SharedRingView<RelicRawInputEvent> inbound_shm_{};
    SharedRingView<RelicTouchCommand> outbound_shm_{};
    MacroScheduler macro_scheduler_;

    std::atomic<bool> engine_running_{false};
    std::thread engine_thread_{};

    std::atomic<bool> key_capture_active_{false};
    std::atomic<int32_t> captured_key_code_{0};

    std::atomic<float> atomic_cursor_x_{1200.0f};
    std::atomic<float> atomic_cursor_y_{540.0f};
    std::atomic<bool> atomic_cursor_visible_{true};
    std::atomic<int32_t> atomic_mode_{static_cast<int32_t>(RELIC_MODE_UI)};

    std::atomic<uint64_t> last_latency_us_{0};
    std::atomic<uint64_t> processed_events_{0};
    std::atomic<uint32_t> events_per_sec_{0};
    std::atomic<uint32_t> ring_latency_us_{0};
};

}

#endif
