#include <jni.h>
#include <algorithm>
#include <array>
#include <csignal>
#include <cstdint>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <unistd.h>
#include "input_engine.hpp"
#include "relic_protocol.h"

namespace {

std::unique_ptr<relic::InputEngine> g_engine;
int g_crash_log_fd = -1;

void relic_crash_signal_handler(int sig) {
    if (g_crash_log_fd >= 0) {
        const char msg_segv[] = "NATIVE_SIGNAL:SIGSEGV\n";
        const char msg_abrt[] = "NATIVE_SIGNAL:SIGABRT\n";
        const char* msg = (sig == SIGSEGV) ? msg_segv : msg_abrt;
        const ssize_t ignored = write(g_crash_log_fd, msg, std::strlen(msg));
        (void)ignored;
    }
    std::signal(sig, SIG_DFL);
    std::raise(sig);
}

}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeInit(
    JNIEnv* env,
    jobject,
    jint width,
    jint height,
    jint displayDpi,
    jint mouseCpi,
    jstring crashLogPath
) {
    if (!g_engine) {
        g_engine = std::make_unique<relic::InputEngine>();
    }
    g_engine->configure_display(width, height, displayDpi, mouseCpi);
    g_engine->start_macro_thread();

    if (crashLogPath != nullptr) {
        const char* raw_path = env->GetStringUTFChars(crashLogPath, nullptr);
        if (raw_path != nullptr) {
            if (g_crash_log_fd >= 0) {
                close(g_crash_log_fd);
            }
            g_crash_log_fd = open(raw_path, O_WRONLY | O_CREAT | O_APPEND, 0600);
            env->ReleaseStringUTFChars(crashLogPath, raw_path);
        }
    }
    std::signal(SIGSEGV, relic_crash_signal_handler);
    std::signal(SIGABRT, relic_crash_signal_handler);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeShutdown(JNIEnv*, jobject) {
    if (g_engine) {
        g_engine->detach_shared_rings();
        g_engine->stop_macro_thread();
        g_engine.reset();
    }
    if (g_crash_log_fd >= 0) {
        close(g_crash_log_fd);
        g_crash_log_fd = -1;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeAttachSharedRings(
    JNIEnv*,
    jobject,
    jint inboundFd,
    jint outboundFd
) {
    if (!g_engine) {
        return JNI_FALSE;
    }
    return g_engine->attach_shared_rings(inboundFd, outboundFd) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeDetachSharedRings(JNIEnv*, jobject) {
    if (g_engine) {
        g_engine->detach_shared_rings();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeInjectTestTap(
    JNIEnv*,
    jobject,
    jint xAbs,
    jint yAbs
) {
    if (!g_engine) {
        return JNI_FALSE;
    }
    return g_engine->inject_test_tap(xAbs, yAbs) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeUpdateDisplayGeometry(
    JNIEnv*,
    jobject,
    jint width,
    jint height,
    jint displayDpi,
    jlong timestampNs
) {
    if (g_engine) {
        g_engine->update_display_geometry(width, height, displayDpi, static_cast<uint64_t>(timestampNs));
    }
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeConfigureView(
    JNIEnv*,
    jobject,
    jfloat sensX,
    jfloat sensY,
    jfloat accel,
    jfloat minCutoff,
    jfloat beta,
    jfloat aimAssist,
    jboolean aimPc,
    jboolean antiStutter,
    jfloat anchorX,
    jfloat anchorY,
    jfloat exclusionX,
    jfloat editGOffset,
    jint editGKey
) {
    if (!g_engine) {
        return;
    }
    relic::ViewParams params{};
    params.sensitivity_x = sensX;
    params.sensitivity_y = sensY;
    params.acceleration = accel;
    params.anti_jitter_min_cutoff = minCutoff;
    params.anti_jitter_beta = beta;
    params.aim_assist_strength = aimAssist;
    params.aim_pc_enabled = (aimPc == JNI_TRUE);
    params.anti_stutter_enabled = (antiStutter == JNI_TRUE);
    params.anchor_x = anchorX;
    params.anchor_y = anchorY;
    params.joystick_exclusion_x = exclusionX;
    params.edit_g_hidden_offset = editGOffset;
    g_engine->configure_view(params, editGKey);
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeSetCursorSpeed(
    JNIEnv*,
    jobject,
    jfloat multiplier
) {
    if (g_engine) {
        g_engine->set_cursor_speed(multiplier);
    }
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeSetOverlayRect(
    JNIEnv*,
    jobject,
    jfloat left,
    jfloat top,
    jfloat right,
    jfloat bottom,
    jboolean visible
) {
    if (g_engine) {
        relic::OverlayRect rect{left, top, right, bottom, visible == JNI_TRUE};
        g_engine->set_overlay_panel_rect(rect);
    }
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeSetHandleRect(
    JNIEnv*,
    jobject,
    jfloat left,
    jfloat top,
    jfloat right,
    jfloat bottom,
    jboolean visible
) {
    if (g_engine) {
        relic::OverlayRect rect{left, top, right, bottom, visible == JNI_TRUE};
        g_engine->set_handle_rect(rect);
    }
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeSetMode(
    JNIEnv*,
    jobject,
    jint mode,
    jlong timestampNs
) {
    if (g_engine) {
        const auto m = static_cast<RelicDaemonMode>(mode);
        g_engine->set_mode(m, static_cast<uint64_t>(timestampNs));
    }
}

JNIEXPORT jboolean JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeReadCursorInto(
    JNIEnv* env,
    jobject,
    jfloatArray out
) {
    if (!g_engine || out == nullptr || env->GetArrayLength(out) < 4) {
        return JNI_FALSE;
    }
    float x = 0.0f;
    float y = 0.0f;
    bool visible = true;
    RelicDaemonMode mode = RELIC_MODE_UI;
    g_engine->read_cursor_state(x, y, visible, mode);
    jfloat buf[4] = {x, y, visible ? 1.0f : 0.0f, static_cast<float>(mode)};
    env->SetFloatArrayRegion(out, 0, 4, buf);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeClearNodes(JNIEnv*, jobject) {
    if (g_engine) {
        g_engine->clear_nodes();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeAddNode(
    JNIEnv*,
    jobject,
    jint kind,
    jint keyCode,
    jint keyUp,
    jint keyDown,
    jint keyLeft,
    jint keyRight,
    jfloat xNorm,
    jfloat yNorm,
    jfloat radiusNorm,
    jint macroIntervalMs,
    jint slot,
    jint macroChannel
) {
    if (!g_engine) {
        return JNI_FALSE;
    }
    relic::MappedNode node{};
    node.kind = static_cast<relic::NodeKind>(kind);
    node.key_code = keyCode;
    node.key_up = keyUp;
    node.key_down = keyDown;
    node.key_left = keyLeft;
    node.key_right = keyRight;
    node.x_norm = xNorm;
    node.y_norm = yNorm;
    node.radius_norm = radiusNorm;
    node.macro_interval_ms = static_cast<uint32_t>(macroIntervalMs);
    node.slot = static_cast<uint8_t>(slot);
    node.macro_channel = static_cast<uint8_t>(macroChannel);
    return g_engine->add_node(node) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeSyncMappingTable(
    JNIEnv* env,
    jobject,
    jintArray kinds,
    jintArray keyCodes,
    jintArray keyUps,
    jintArray keyDowns,
    jintArray keyLefts,
    jintArray keyRights,
    jfloatArray xNorms,
    jfloatArray yNorms,
    jfloatArray radiusNorms,
    jintArray macroIntervals,
    jintArray slots,
    jintArray macroChannels,
    jint count,
    jlong timestampNs
) {
    if (!g_engine || count < 0) {
        return JNI_FALSE;
    }
    const std::size_t n = std::min<std::size_t>(static_cast<std::size_t>(count), relic::InputEngine::kMaxNodes);
    std::array<relic::MappedNode, relic::InputEngine::kMaxNodes> table{};
    if (n > 0) {
        if (!kinds || !keyCodes || !keyUps || !keyDowns || !keyLefts || !keyRights ||
            !xNorms || !yNorms || !radiusNorms || !macroIntervals || !slots || !macroChannels) {
            return JNI_FALSE;
        }
        std::array<jint, relic::InputEngine::kMaxNodes> b_kinds{};
        std::array<jint, relic::InputEngine::kMaxNodes> b_keys{};
        std::array<jint, relic::InputEngine::kMaxNodes> b_ups{};
        std::array<jint, relic::InputEngine::kMaxNodes> b_downs{};
        std::array<jint, relic::InputEngine::kMaxNodes> b_lefts{};
        std::array<jint, relic::InputEngine::kMaxNodes> b_rights{};
        std::array<jfloat, relic::InputEngine::kMaxNodes> b_xs{};
        std::array<jfloat, relic::InputEngine::kMaxNodes> b_ys{};
        std::array<jfloat, relic::InputEngine::kMaxNodes> b_radii{};
        std::array<jint, relic::InputEngine::kMaxNodes> b_intervals{};
        std::array<jint, relic::InputEngine::kMaxNodes> b_slots{};
        std::array<jint, relic::InputEngine::kMaxNodes> b_channels{};
        const jsize len = static_cast<jsize>(n);
        env->GetIntArrayRegion(kinds, 0, len, b_kinds.data());
        env->GetIntArrayRegion(keyCodes, 0, len, b_keys.data());
        env->GetIntArrayRegion(keyUps, 0, len, b_ups.data());
        env->GetIntArrayRegion(keyDowns, 0, len, b_downs.data());
        env->GetIntArrayRegion(keyLefts, 0, len, b_lefts.data());
        env->GetIntArrayRegion(keyRights, 0, len, b_rights.data());
        env->GetFloatArrayRegion(xNorms, 0, len, b_xs.data());
        env->GetFloatArrayRegion(yNorms, 0, len, b_ys.data());
        env->GetFloatArrayRegion(radiusNorms, 0, len, b_radii.data());
        env->GetIntArrayRegion(macroIntervals, 0, len, b_intervals.data());
        env->GetIntArrayRegion(slots, 0, len, b_slots.data());
        env->GetIntArrayRegion(macroChannels, 0, len, b_channels.data());
        for (std::size_t i = 0; i < n; ++i) {
            table[i].kind = static_cast<relic::NodeKind>(b_kinds[i]);
            table[i].key_code = b_keys[i];
            table[i].key_up = b_ups[i];
            table[i].key_down = b_downs[i];
            table[i].key_left = b_lefts[i];
            table[i].key_right = b_rights[i];
            table[i].x_norm = b_xs[i];
            table[i].y_norm = b_ys[i];
            table[i].radius_norm = b_radii[i];
            table[i].macro_interval_ms = static_cast<uint32_t>(b_intervals[i]);
            table[i].slot = static_cast<uint8_t>(b_slots[i]);
            table[i].macro_channel = static_cast<uint8_t>(b_channels[i]);
        }
    }
    g_engine->sync_mapping_table(table.data(), n, static_cast<uint64_t>(timestampNs));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeSetKeyCaptureEnabled(
    JNIEnv*,
    jobject,
    jboolean enabled
) {
    if (g_engine) {
        g_engine->set_key_capture_enabled(enabled == JNI_TRUE);
    }
}

JNIEXPORT jint JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeConsumeCapturedKey(
    JNIEnv*,
    jobject
) {
    if (!g_engine) {
        return 0;
    }
    return static_cast<jint>(g_engine->consume_captured_key());
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeProcessRawEvent(
    JNIEnv*,
    jobject,
    jlong timestampNs,
    jint evType,
    jint code,
    jint value,
    jint deviceCpi
) {
    if (!g_engine) {
        return;
    }
    RelicRawInputEvent ev{};
    ev.timestamp_ns = static_cast<uint64_t>(timestampNs);
    ev.ev_type = static_cast<uint16_t>(evType);
    ev.code = static_cast<uint16_t>(code);
    ev.value = value;
    ev.device_cpi = static_cast<uint16_t>(deviceCpi);
    g_engine->process_raw_event(ev);
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeToggleEditG(
    JNIEnv*,
    jobject,
    jlong timestampNs
) {
    if (g_engine) {
        g_engine->toggle_edit_g(static_cast<uint64_t>(timestampNs));
    }
}

JNIEXPORT jfloatArray JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeSnapshotTelemetry(
    JNIEnv* env,
    jobject
) {
    jfloatArray arr = env->NewFloatArray(8);
    if (arr == nullptr) {
        return nullptr;
    }
    jfloat values[8] = {0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f};
    if (g_engine) {
        const auto st = g_engine->snapshot_stats();
        values[0] = st.cursor_x;
        values[1] = st.cursor_y;
        values[2] = static_cast<float>(st.mode);
        values[3] = st.cursor_visible ? 1.0f : 0.0f;
        values[4] = static_cast<float>(st.last_input_latency_us);
        values[5] = static_cast<float>(st.events_per_sec);
        values[6] = static_cast<float>(st.ring_latency_us);
        values[7] = static_cast<float>(st.processed_events);
    }
    env->SetFloatArrayRegion(arr, 0, 8, values);
    return arr;
}

JNIEXPORT jint JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeProtocolVersion(JNIEnv*, jobject) {
    return static_cast<jint>(RELIC_PROTO_VERSION);
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeSetAdvancedModifiers(
    JNIEnv*,
    jobject,
    jint adsKey,
    jfloat adsMult,
    jfloat yBoost,
    jint walkKey,
    jfloat walkRatio
) {
    if (g_engine) {
        g_engine->set_advanced_modifiers(adsKey, adsMult, yBoost, walkKey, walkRatio);
    }
}

JNIEXPORT void JNICALL
Java_com_relicmp_noxora_core_nativeengine_NativeEngineBridge_nativeInjectTouchAction(
    JNIEnv*,
    jobject,
    jint slot,
    jint action,
    jint trackingId,
    jint xAbs,
    jint yAbs
) {
    if (g_engine) {
        g_engine->inject_touch_action(
            static_cast<uint8_t>(std::clamp(slot, 0, 31)),
            static_cast<uint8_t>(action),
            trackingId,
            xAbs,
            yAbs
        );
    }
}

}
