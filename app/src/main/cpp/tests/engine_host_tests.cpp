#include <cassert>
#include <cmath>
#include <cstdint>
#include <iostream>
#include <thread>
#include "input_engine.hpp"
#include "one_euro_filter.hpp"
#include "relic_protocol.h"
#include "spsc_ring.hpp"
#include "view_engine.hpp"

namespace {

void test_spsc_ring_fifo() {
    relic::SpscRingBuffer<int, 16> ring;
    for (int i = 0; i < 15; ++i) {
        assert(ring.try_push(i * 3));
    }
    assert(!ring.try_push(999));
    for (int i = 0; i < 15; ++i) {
        int val = -1;
        assert(ring.try_pop(val));
        assert(val == i * 3);
    }
    int empty = 0;
    assert(!ring.try_pop(empty));
}

void test_spsc_ring_stress_and_wraparound() {
    relic::SpscRingBuffer<uint32_t, 1024> ring;
    constexpr uint32_t kTotalItems = 65536U;
    std::thread producer([&ring]() {
        for (uint32_t i = 0; i < kTotalItems; ++i) {
            while (!ring.try_push(i)) {
                std::this_thread::yield();
            }
        }
    });
    for (uint32_t expected = 0; expected < kTotalItems; ++expected) {
        uint32_t actual = 0;
        while (!ring.try_pop(actual)) {
            std::this_thread::yield();
        }
        assert(actual == expected);
    }
    producer.join();
}

void test_protocol_parser_and_version_validation() {
    static_assert(sizeof(RelicControlHeader) == 16);
    static_assert(sizeof(RelicHandshakePayload) == 16);
    static_assert(sizeof(RelicTelemetryPayload) == 32);
    static_assert(sizeof(RelicTestInjectPayload) == 8);
    static_assert(sizeof(RelicDisplayApplyPayload) == 16);
    static_assert(sizeof(RelicDisplayStatusPayload) == 28);
    static_assert(sizeof(RelicRawInputEvent) == 24);
    static_assert(sizeof(RelicTouchCommand) == 24);
    static_assert(sizeof(RelicSharedRingHeader) == 192);

    uint8_t payload[] = {'R', 'E', 'L', 'I', 'C', '1'};
    const uint32_t crc1 = relic_crc32_compute(payload, sizeof(payload));
    const uint32_t crc2 = relic_crc32_compute(payload, sizeof(payload));
    assert(crc1 == crc2);
    assert(crc1 != 0U);
    payload[0] ^= 0xFFU;
    const uint32_t crc_tampered = relic_crc32_compute(payload, sizeof(payload));
    assert(crc_tampered != crc1);

    RelicControlHeader hdr{};
    hdr.magic = RELIC_PROTO_MAGIC;
    hdr.version = RELIC_PROTO_VERSION;
    hdr.msg_type = RELIC_MSG_TEST_INJECT;
    hdr.payload_len = sizeof(RelicTestInjectPayload);
    hdr.crc32 = crc1;
    assert(hdr.magic == 0x524D5031U);
    assert(hdr.version == 1U);
}

void test_inject_test_tap_commands() {
    relic::InputEngine engine;
    engine.configure_display(2400, 1080, 420, 800);
    assert(engine.inject_test_tap(1200, 540));

    RelicTouchCommand cmd{};
    assert(engine.pop_touch_command(cmd));
    assert(cmd.action == RELIC_TOUCH_DOWN);
    assert(cmd.x_abs == 1200 && cmd.y_abs == 540);
    assert(engine.pop_touch_command(cmd));
    assert(cmd.action == RELIC_TOUCH_SYNC_BATCH);
    assert(engine.pop_touch_command(cmd));
    assert(cmd.action == RELIC_TOUCH_UP);
    assert(cmd.tracking_id == -1);
    assert(engine.pop_touch_command(cmd));
    assert(cmd.action == RELIC_TOUCH_SYNC_BATCH);
}

void test_one_euro_antijitter() {
    relic::OneEuroFilter filter(1.2f, 0.02f);
    float raw_sum = 0.0f;
    float filtered_sum = 0.0f;
    for (int i = 0; i < 50; ++i) {
        const float jitter = (i % 2 == 0) ? 1.0f : -1.0f;
        const float out = filter.filter(jitter, 0.008f);
        if (i >= 10) {
            raw_sum += std::fabs(jitter);
            filtered_sum += std::fabs(out);
        }
    }
    assert(filtered_sum < raw_sum * 0.65f);
}

void test_view_leapfrog_zero_gap() {
    relic::ViewEngine view;
    relic::ViewParams params{};
    params.sensitivity_x = 8.0f;
    params.sensitivity_y = 6.0f;
    params.anchor_x = 0.68f;
    params.anchor_y = 0.50f;
    params.joystick_exclusion_x = 0.36f;
    view.configure(params, 2400, 1080);

    relic::TouchEmitBatch batch{};
    uint64_t ts = 1000000000ULL;
    view.set_active(true, ts, batch);
    assert(batch.count == 1U);
    assert(batch.commands[0].action == RELIC_TOUCH_DOWN);

    bool saw_leapfrog_order = false;
    for (int step = 0; step < 120; ++step) {
        ts += 8000000ULL;
        view.process_delta(45.0f, 0.0f, ts, batch);
        if (batch.count == 3U &&
            batch.commands[0].action == RELIC_TOUCH_DOWN &&
            batch.commands[1].action == RELIC_TOUCH_UP &&
            batch.commands[0].slot != batch.commands[1].slot) {
            saw_leapfrog_order = true;
        }
    }
    assert(saw_leapfrog_order);
    assert(view.leapfrog_count() > 0U);
}

void test_multitouch_joystick_view_fire_isolation() {
    relic::InputEngine engine;
    engine.configure_display(2400, 1080, 420, 800);
    relic::ViewParams vp{};
    engine.configure_view(vp, 34);

    relic::MappedNode joy{};
    joy.kind = relic::NodeKind::kJoystick;
    joy.key_up = 17;
    joy.key_down = 31;
    joy.key_left = 30;
    joy.key_right = 32;
    joy.x_norm = 0.16f;
    joy.y_norm = 0.72f;
    joy.radius_norm = 0.10f;
    assert(engine.add_node(joy));

    relic::MappedNode fire{};
    fire.kind = relic::NodeKind::kClick;
    fire.key_code = 0x110;
    fire.x_norm = 0.85f;
    fire.y_norm = 0.75f;
    fire.slot = 4;
    assert(engine.add_node(fire));

    engine.toggle_edit_g(1000000ULL);

    RelicRawInputEvent ev_w{2000000ULL, 1, 17, 1, 0, 800, 0};
    RelicRawInputEvent ev_fire{3000000ULL, 1, 0x110, 1, 0, 800, 0};
    RelicRawInputEvent ev_look{4000000ULL, 2, 0, 35, 0, 800, 0};
    engine.process_raw_event(ev_w);
    engine.process_raw_event(ev_fire);
    engine.process_raw_event(ev_look);

    bool saw_joy = false;
    bool saw_fire = false;
    bool saw_view = false;
    RelicTouchCommand cmd{};
    while (engine.pop_touch_command(cmd)) {
        if (cmd.slot == 3 && cmd.action == RELIC_TOUCH_MOVE) {
            saw_joy = true;
            assert(cmd.x_abs < 800);
        }
        if (cmd.slot == 4 && cmd.action == RELIC_TOUCH_DOWN) {
            saw_fire = true;
        }
        if ((cmd.slot == 1 || cmd.slot == 2) && cmd.action == RELIC_TOUCH_MOVE) {
            saw_view = true;
            assert(cmd.x_abs > 900);
        }
    }
    assert(saw_joy);
    assert(saw_fire);
    assert(saw_view);
}

void test_cursor_cpi_density_scaling() {
    const float s800_420 = relic::InputEngine::compute_pixels_per_count(420, 800, 1.0f);
    const float s1600_420 = relic::InputEngine::compute_pixels_per_count(420, 1600, 1.0f);
    assert(std::fabs(s800_420 - 0.525f) < 0.0001f);
    assert(std::fabs(s1600_420 - 0.2625f) < 0.0001f);
    assert(std::fabs((800.0f * s800_420) - 420.0f) < 0.01f);
    assert(std::fabs((1600.0f * s1600_420) - 420.0f) < 0.01f);

    const float s800_420_2x = relic::InputEngine::compute_pixels_per_count(420, 800, 2.0f);
    assert(std::fabs(s800_420_2x - (s800_420 * 2.0f)) < 0.0001f);

    relic::InputEngine engine;
    engine.configure_display(2400, 1080, 420, 800);
    engine.set_cursor_speed(1.0f);
    const auto before = engine.snapshot_stats();
    RelicRawInputEvent move_x{1000000ULL, 2, 0, 100, 0, 800, 0};
    RelicRawInputEvent move_y{1001000ULL, 2, 1, -40, 0, 800, 0};
    engine.process_raw_event(move_x);
    engine.process_raw_event(move_y);
    const auto after = engine.snapshot_stats();
    assert(std::fabs((after.cursor_x - before.cursor_x) - 52.5f) < 0.01f);
    assert(std::fabs((after.cursor_y - before.cursor_y) - (-21.0f)) < 0.01f);
}

void test_game_ui_state_machine_and_single_source_tap() {
    relic::InputEngine engine;
    engine.configure_display(2400, 1080, 420, 800);
    engine.set_cursor_speed(1.0f);
    engine.set_handle_rect(relic::OverlayRect{1100.0f, 0.0f, 1300.0f, 48.0f, true});
    engine.set_overlay_panel_rect(relic::OverlayRect{400.0f, 100.0f, 2000.0f, 980.0f, true});

    assert(engine.snapshot_stats().mode == RELIC_MODE_UI);
    assert(engine.snapshot_stats().cursor_visible);

    RelicRawInputEvent dx{2000000ULL, 2, 0, 80, 0, 800, 0};
    engine.process_raw_event(dx);
    const auto snap = engine.snapshot_stats();
    const int32_t expected_x = static_cast<int32_t>(std::lround(snap.cursor_x));
    const int32_t expected_y = static_cast<int32_t>(std::lround(snap.cursor_y));

    RelicRawInputEvent click_down{2005000ULL, 1, 0x110, 1, 0, 800, 0};
    RelicRawInputEvent click_up{2010000ULL, 1, 0x110, 0, 0, 800, 0};
    engine.process_raw_event(click_down);
    engine.process_raw_event(click_up);

    bool matched_down = false;
    bool matched_up = false;
    RelicTouchCommand cmd{};
    while (engine.pop_touch_command(cmd)) {
        if (cmd.action == RELIC_TOUCH_DOWN && cmd.x_abs == expected_x && cmd.y_abs == expected_y) {
            matched_down = true;
        }
        if (cmd.action == RELIC_TOUCH_UP && cmd.x_abs == expected_x && cmd.y_abs == expected_y) {
            matched_up = true;
        }
    }
    assert(matched_down && matched_up);

    engine.process_raw_event(click_down);
    engine.set_overlay_panel_rect(relic::OverlayRect{0.0f, 0.0f, 0.0f, 0.0f, false});
    engine.set_mode(RELIC_MODE_GAME, 2020000ULL);
    assert(engine.snapshot_stats().mode == RELIC_MODE_GAME);
    assert(!engine.snapshot_stats().cursor_visible);

    bool released_on_switch = false;
    while (engine.pop_touch_command(cmd)) {
        if (cmd.action == RELIC_TOUCH_UP && cmd.slot == 0) {
            released_on_switch = true;
        }
    }
    assert(released_on_switch);

    engine.set_mode(RELIC_MODE_UI, 2030000ULL);
    assert(engine.snapshot_stats().mode == RELIC_MODE_UI);
    assert(engine.snapshot_stats().cursor_visible);
    assert(std::fabs(engine.snapshot_stats().cursor_x - snap.cursor_x) < 0.01f);
}

void test_compact_mapping_table_diff_update_and_slot_isolation() {
    relic::InputEngine engine;
    engine.configure_display(2400, 1080, 420, 800);

    std::array<relic::MappedNode, 4> table{};
    table[0].kind = relic::NodeKind::kClick;
    table[0].key_code = 0x110;
    table[0].x_norm = 0.80f;
    table[0].y_norm = 0.70f;
    table[0].slot = 4;

    table[1].kind = relic::NodeKind::kClick;
    table[1].key_code = 0x112;
    table[1].x_norm = 0.60f;
    table[1].y_norm = 0.50f;
    table[1].slot = 5;

    table[2].kind = relic::NodeKind::kJoystick;
    table[2].key_up = 17;
    table[2].key_down = 31;
    table[2].key_left = 30;
    table[2].key_right = 32;
    table[2].x_norm = 0.20f;
    table[2].y_norm = 0.75f;
    table[2].radius_norm = 0.10f;
    table[2].slot = 3;

    table[3].kind = relic::NodeKind::kTypingMode;
    table[3].key_code = 50;
    table[3].slot = 0;

    engine.sync_mapping_table(table.data(), 4, 1000000ULL);
    engine.set_mode(RELIC_MODE_GAME, 1005000ULL);

    engine.process_raw_event(RelicRawInputEvent{1010000ULL, 1, 17, 1, 0, 800, 0});
    engine.process_raw_event(RelicRawInputEvent{1011000ULL, 1, 0x110, 1, 0, 800, 0});
    engine.process_raw_event(RelicRawInputEvent{1012000ULL, 1, 0x112, 1, 0, 800, 0});

    bool saw_slot3 = false;
    bool saw_slot4 = false;
    bool saw_slot5 = false;
    RelicTouchCommand cmd{};
    while (engine.pop_touch_command(cmd)) {
        if (cmd.slot == 3 && cmd.action == RELIC_TOUCH_MOVE) {
            saw_slot3 = true;
            assert(cmd.x_abs == 480);
            assert(cmd.y_abs < 810);
        }
        if (cmd.slot == 4 && cmd.action == RELIC_TOUCH_DOWN) {
            saw_slot4 = true;
            assert(cmd.x_abs == 1920 && cmd.y_abs == 756);
        }
        if (cmd.slot == 5 && cmd.action == RELIC_TOUCH_DOWN) {
            saw_slot5 = true;
            assert(cmd.x_abs == 1440 && cmd.y_abs == 540);
        }
    }
    assert(saw_slot3 && saw_slot4 && saw_slot5);

    table[1].x_norm = 0.65f;
    engine.sync_mapping_table(table.data(), 4, 1020000ULL);

    bool unexpected_joystick_up = false;
    while (engine.pop_touch_command(cmd)) {
        if (cmd.slot == 3 && cmd.action == RELIC_TOUCH_UP) {
            unexpected_joystick_up = true;
        }
    }
    assert(!unexpected_joystick_up);

    engine.process_raw_event(RelicRawInputEvent{1030000ULL, 1, 50, 1, 0, 800, 0});
    assert(engine.snapshot_stats().mode == RELIC_MODE_TYPING);
    bool released_joy_on_typing = false;
    bool released_click4_on_typing = false;
    while (engine.pop_touch_command(cmd)) {
        if (cmd.slot == 3 && cmd.action == RELIC_TOUCH_UP) released_joy_on_typing = true;
        if (cmd.slot == 4 && cmd.action == RELIC_TOUCH_UP) released_click4_on_typing = true;
    }
    assert(released_joy_on_typing && released_click4_on_typing);

    engine.process_raw_event(RelicRawInputEvent{1035000ULL, 1, 30, 1, 0, 800, 0});
    bool saw_passthrough = false;
    while (engine.pop_touch_command(cmd)) {
        if (cmd.action == RELIC_KEY_PASSTHROUGH && cmd.x_abs == 30 && cmd.y_abs == 1) {
            saw_passthrough = true;
        }
    }
    assert(saw_passthrough);

    engine.process_raw_event(RelicRawInputEvent{1040000ULL, 1, 50, 1, 0, 800, 0});
    assert(engine.snapshot_stats().mode == RELIC_MODE_GAME);
}

void test_daemon_raw_key_capture_mouse_and_keyboard() {
    relic::InputEngine engine;
    engine.configure_display(2400, 1080, 420, 800);
    engine.set_mode(RELIC_MODE_GAME, 2000000ULL);

    engine.set_key_capture_enabled(true);
    engine.process_raw_event(RelicRawInputEvent{2001000ULL, 1, 0x112, 1, 0, 800, 0});
    assert(engine.consume_captured_key() == 0x112);
    assert(engine.consume_captured_key() == 0);

    engine.set_key_capture_enabled(true);
    engine.process_raw_event(RelicRawInputEvent{2002000ULL, 1, 0x113, 1, 0, 800, 0});
    assert(engine.consume_captured_key() == 0x113);

    engine.set_key_capture_enabled(true);
    engine.process_raw_event(RelicRawInputEvent{2003000ULL, 1, 57, 1, 0, 800, 0});
    assert(engine.consume_captured_key() == 57);

    RelicTouchCommand cmd{};
    assert(!engine.pop_touch_command(cmd));
}

void test_view_infinity_simulation_harness() {
    relic::ViewEngine view;
    relic::ViewParams params{};
    params.sensitivity_x = 6.5f;
    params.sensitivity_y = 5.5f;
    params.acceleration = 0.45f;
    params.anti_jitter_min_cutoff = 1.2f;
    params.anti_jitter_beta = 0.02f;
    params.aim_assist_strength = 0.40f;
    params.aim_pc_enabled = true;
    params.anti_stutter_enabled = true;
    params.anchor_x = 0.68f;
    params.anchor_y = 0.50f;
    params.joystick_exclusion_x = 0.36f;
    view.configure(params, 2400, 1080);

    assert(relic::ViewEngine::map_sensitivity_curve(0.0f) < relic::ViewEngine::map_sensitivity_curve(5.0f));
    assert(relic::ViewEngine::map_sensitivity_curve(5.0f) < relic::ViewEngine::map_sensitivity_curve(10.0f));
    assert(std::fabs(relic::ViewEngine::map_acceleration_gain(0.0f, 3000.0f) - 1.0f) < 0.0001f);
    assert(relic::ViewEngine::map_acceleration_gain(1.0f, 3000.0f) > 1.0f);

    uint64_t ts = 1000000000ULL;
    relic::TouchEmitBatch batch{};
    view.set_active(true, ts, batch);
    assert(batch.count == 1U);

    int active_touches = 1;
    int zero_touch_frames = 0;
    int out_of_bounds = 0;
    int joystick_violations = 0;
    int last_tid = batch.commands[0].tracking_id;
    float max_step_jump = 0.0f;
    float prev_x = static_cast<float>(batch.commands[0].x_abs);
    float prev_y = static_cast<float>(batch.commands[0].y_abs);
    const float joy_limit_px = params.joystick_exclusion_x * 2400.0f;

    auto validate_batch = [&](const relic::TouchEmitBatch& b) {
        bool reanchored = false;
        for (uint32_t i = 0; i < b.count; ++i) {
            const auto& c = b.commands[i];
            if (c.action == RELIC_TOUCH_DOWN) {
                ++active_touches;
                assert(c.tracking_id > last_tid);
                last_tid = c.tracking_id;
                reanchored = true;
            } else if (c.action == RELIC_TOUCH_UP) {
                --active_touches;
                assert(c.tracking_id == -1);
                assert(active_touches >= 1);
            } else if (c.action == RELIC_TOUCH_MOVE) {
                assert(c.tracking_id == last_tid);
                if (c.x_abs < 0 || c.x_abs >= 2400 || c.y_abs < 0 || c.y_abs >= 1080) {
                    ++out_of_bounds;
                }
                if (static_cast<float>(c.x_abs) <= joy_limit_px) {
                    ++joystick_violations;
                }
                if (!reanchored) {
                    const float step_d = std::hypot(
                        static_cast<float>(c.x_abs) - prev_x,
                        static_cast<float>(c.y_abs) - prev_y
                    );
                    max_step_jump = std::max(max_step_jump, step_d);
                }
                prev_x = static_cast<float>(c.x_abs);
                prev_y = static_cast<float>(c.y_abs);
            }
        }
        if (active_touches <= 0) {
            ++zero_touch_frames;
        }
    };

    const float dirs[8][2] = {
        {28.0f, 0.0f}, {-28.0f, 0.0f}, {0.0f, 24.0f}, {0.0f, -24.0f},
        {22.0f, 18.0f}, {-22.0f, 18.0f}, {22.0f, -18.0f}, {-22.0f, -18.0f}
    };
    for (int d = 0; d < 8; ++d) {
        for (int step = 0; step < 120; ++step) {
            ts += 8000000ULL;
            view.process_delta(dirs[d][0], dirs[d][1], ts, batch);
            validate_batch(batch);
        }
    }

    for (int step = 0; step < 240; ++step) {
        const float angle = static_cast<float>(step) * 0.12f;
        ts += 8000000ULL;
        view.process_delta(std::cos(angle) * 20.0f, std::sin(angle) * 20.0f, ts, batch);
        validate_batch(batch);
    }

    for (int step = 0; step < 100; ++step) {
        const float micro = (step % 2 == 0) ? 1.2f : -1.2f;
        ts += 8000000ULL;
        view.process_delta(micro, -micro * 0.5f, ts, batch);
        validate_batch(batch);
    }

    assert(zero_touch_frames == 0);
    assert(out_of_bounds == 0);
    assert(joystick_violations == 0);
    assert(view.leapfrog_count() >= 4U);
    assert(max_step_jump < 260.0f);

    ts += 8000000ULL;
    view.set_active(false, ts, batch);
    assert(batch.count == 1U && batch.commands[0].action == RELIC_TOUCH_UP);
    assert(std::abs(view.current_x() - static_cast<int32_t>(std::lround(params.anchor_x * 2400.0f))) <= 2);
    assert(std::abs(view.current_y() - static_cast<int32_t>(std::lround(params.anchor_y * 1080.0f))) <= 2);
}

void test_dynamic_display_geometry_rescaling() {
    relic::InputEngine engine;
    engine.configure_display(2400, 1080, 420, 800);
    engine.set_mode(RELIC_MODE_GAME, 1000000ULL);

    relic::MappedNode fire{};
    fire.kind = relic::NodeKind::kClick;
    fire.key_code = 0x110;
    fire.x_norm = 0.75f;
    fire.y_norm = 0.50f;
    fire.slot = 4;
    assert(engine.add_node(fire));

    engine.process_raw_event(RelicRawInputEvent{1010000ULL, 1, 0x110, 1, 0, 800, 0});
    RelicTouchCommand cmd{};
    while (engine.pop_touch_command(cmd)) {}

    engine.update_display_geometry(1600, 720, 320, 1020000ULL);
    bool saw_release_all = false;
    bool saw_fire_up = false;
    while (engine.pop_touch_command(cmd)) {
        if (cmd.action == RELIC_TOUCH_RELEASE_ALL) saw_release_all = true;
        if (cmd.slot == 4 && cmd.action == RELIC_TOUCH_UP) saw_fire_up = true;
    }
    assert(saw_release_all && saw_fire_up);

    engine.process_raw_event(RelicRawInputEvent{1030000ULL, 1, 0x110, 1, 0, 800, 0});
    bool saw_rescaled_fire = false;
    while (engine.pop_touch_command(cmd)) {
        if (cmd.slot == 4 && cmd.action == RELIC_TOUCH_DOWN) {
            assert(cmd.x_abs == 1200 && cmd.y_abs == 360);
            saw_rescaled_fire = true;
        }
    }
    assert(saw_rescaled_fire);
}

void test_macro_interval_precision_1_to_1000ms() {
    const uint32_t intervals[] = {1U, 10U, 40U, 100U, 1000U};
    for (uint32_t ms : intervals) {
        relic::SpscRingBuffer<RelicTouchCommand, RELIC_RING_CAPACITY> ring;
        relic::MacroScheduler sched(ring);
        sched.configure_channel(0, 11, 1850, 720, ms);
        sched.set_channel_active(0, true);

        const uint64_t half_ns = std::max<uint64_t>(500000ULL, static_cast<uint64_t>(ms) * 500000ULL);
        uint64_t now = 1000000000ULL;
        uint64_t last_down_ns = 0;
        uint64_t max_dev_ns = 0;
        int downs = 0;
        int ups = 0;

        for (int k = 0; k < 20; ++k) {
            sched.step_at(now);
            RelicTouchCommand cmd{};
            while (ring.try_pop(cmd)) {
                assert(cmd.slot == 11);
                if (cmd.action == RELIC_TOUCH_DOWN) {
                    if (last_down_ns > 0) {
                        const uint64_t actual = cmd.timestamp_ns - last_down_ns;
                        const uint64_t expected = half_ns * 2ULL;
                        const uint64_t dev = (actual >= expected) ? (actual - expected) : (expected - actual);
                        max_dev_ns = std::max(max_dev_ns, dev);
                    }
                    last_down_ns = cmd.timestamp_ns;
                    ++downs;
                } else if (cmd.action == RELIC_TOUCH_UP) {
                    ++ups;
                }
            }
            now += half_ns;
        }

        sched.set_channel_active(0, false);
        sched.step_at(now);
        RelicTouchCommand cmd{};
        while (ring.try_pop(cmd)) {
            if (cmd.action == RELIC_TOUCH_UP) {
                ++ups;
            }
        }
        assert(downs >= 8);
        assert(downs == ups);
        assert(max_dev_ns == 0ULL);
    }
}

void test_six_mandatory_multitouch_scenarios_and_random_stress() {
    relic::InputEngine engine;
    engine.configure_display(2400, 1080, 420, 800);
    relic::ViewParams vp{};
    vp.sensitivity_x = 6.0f;
    vp.sensitivity_y = 5.0f;
    vp.joystick_exclusion_x = 0.36f;
    engine.configure_view(vp, 34);

    std::array<relic::MappedNode, 3> table{};
    table[0].kind = relic::NodeKind::kJoystick;
    table[0].key_up = 17;
    table[0].key_down = 31;
    table[0].key_left = 30;
    table[0].key_right = 32;
    table[0].x_norm = 0.16f;
    table[0].y_norm = 0.72f;
    table[0].radius_norm = 0.10f;
    table[0].slot = 3;

    table[1].kind = relic::NodeKind::kClick;
    table[1].key_code = 0x110;
    table[1].x_norm = 0.86f;
    table[1].y_norm = 0.74f;
    table[1].slot = 4;

    table[2].kind = relic::NodeKind::kMacro;
    table[2].key_code = 19;
    table[2].x_norm = 0.78f;
    table[2].y_norm = 0.56f;
    table[2].macro_interval_ms = 40;
    table[2].slot = 11;
    table[2].macro_channel = 0;

    engine.sync_mapping_table(table.data(), 3, 1000000ULL);
    engine.toggle_edit_g(2000000ULL);

    bool slot_active[16]{};
    int view_moves = 0;
    int joy_moves = 0;
    int fire_downs = 0;
    int macro_downs = 0;

    auto drain_and_verify = [&]() {
        RelicTouchCommand c{};
        while (engine.pop_touch_command(c)) {
            if (c.action == RELIC_TOUCH_RELEASE_ALL) {
                for (bool& s : slot_active) s = false;
                continue;
            }
            if (c.action == RELIC_TOUCH_SYNC_BATCH || c.action == RELIC_KEY_PASSTHROUGH) {
                continue;
            }
            assert(c.slot < 16);
            if (c.action == RELIC_TOUCH_DOWN) {
                slot_active[c.slot] = true;
                if (c.slot == 4) ++fire_downs;
                if (c.slot == 11) ++macro_downs;
            } else if (c.action == RELIC_TOUCH_UP) {
                slot_active[c.slot] = false;
            } else if (c.action == RELIC_TOUCH_MOVE) {
                if (c.slot == 1 || c.slot == 2) {
                    assert(c.x_abs > 864);
                    ++view_moves;
                }
                if (c.slot == 3) {
                    assert(c.x_abs < 700);
                    ++joy_moves;
                }
            }
        }
    };

    uint64_t ts = 100000000ULL;
    engine.process_raw_event(RelicRawInputEvent{ts, 1, 17, 1, 0, 800, 0});
    engine.process_raw_event(RelicRawInputEvent{ts + 1000000ULL, 1, 0x110, 1, 0, 800, 0});
    engine.process_raw_event(RelicRawInputEvent{ts + 2000000ULL, 1, 19, 1, 0, 800, 0});

    uint32_t rng = 0x1234ABCDU;
    for (int step = 0; step < 400; ++step) {
        ts += 10000000ULL;
        rng = rng * 1664525U + 1013904223U;
        const int dx = static_cast<int>((rng >> 16) % 41U) - 20;
        const int dy = static_cast<int>((rng >> 8) % 21U) - 10;
        engine.process_raw_event(RelicRawInputEvent{ts, 2, 0, dx, 0, 800, 0});
        engine.process_raw_event(RelicRawInputEvent{ts + 100000ULL, 2, 1, dy, 0, 800, 0});
        if (step % 25 == 0) {
            const int v = ((step / 25) % 2 == 0) ? 1 : 0;
            engine.process_raw_event(RelicRawInputEvent{ts + 200000ULL, 1, 0x110, v, 0, 800, 0});
            engine.process_raw_event(RelicRawInputEvent{ts + 300000ULL, 1, 32, v, 0, 800, 0});
        }
        engine.step_macros_for_test(ts + 500000ULL);
        drain_and_verify();
    }

    assert(view_moves > 200);
    assert(joy_moves > 0);
    assert(fire_downs > 4);
    assert(macro_downs > 50);

    ts += 10000000ULL;
    engine.process_raw_event(RelicRawInputEvent{ts, 1, 17, 0, 0, 800, 0});
    engine.process_raw_event(RelicRawInputEvent{ts + 100000ULL, 1, 32, 0, 0, 800, 0});
    engine.process_raw_event(RelicRawInputEvent{ts + 200000ULL, 1, 0x110, 0, 0, 800, 0});
    engine.process_raw_event(RelicRawInputEvent{ts + 300000ULL, 1, 19, 0, 0, 800, 0});
    engine.step_macros_for_test(ts + 400000ULL);
    engine.set_mode(RELIC_MODE_UI, ts + 500000ULL);
    drain_and_verify();

    for (int s = 0; s < 16; ++s) {
        assert(!slot_active[s]);
    }
}

}

int main() {
    test_spsc_ring_fifo();
    test_spsc_ring_stress_and_wraparound();
    test_protocol_parser_and_version_validation();
    test_inject_test_tap_commands();
    test_cursor_cpi_density_scaling();
    test_game_ui_state_machine_and_single_source_tap();
    test_compact_mapping_table_diff_update_and_slot_isolation();
    test_daemon_raw_key_capture_mouse_and_keyboard();
    test_one_euro_antijitter();
    test_view_leapfrog_zero_gap();
    test_multitouch_joystick_view_fire_isolation();
    test_view_infinity_simulation_harness();
    test_dynamic_display_geometry_rescaling();
    test_macro_interval_precision_1_to_1000ms();
    test_six_mandatory_multitouch_scenarios_and_random_stress();
    std::cout << "ALL RELIC C++20 HOST TESTS PASSED\n";
    return 0;
}
