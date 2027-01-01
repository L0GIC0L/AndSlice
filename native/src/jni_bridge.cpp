// JNI entry points for io.github.l0gic0l.andslice.engine.NativeEngine.
#include <jni.h>

#include <algorithm>
#include <string>
#include <utility>
#include <vector>

#include "Engine.hpp"
#include "SceneRenderer.hpp"

using andslice::Engine;
using andslice::SceneRenderer;

namespace {

JavaVM* g_vm = nullptr;

std::string to_string(JNIEnv* env, jstring s)
{
    if (s == nullptr)
        return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

jstring to_jstring(JNIEnv* env, const std::string& s) { return env->NewStringUTF(s.c_str()); }

std::vector<std::string> to_strings(JNIEnv* env, jobjectArray array)
{
    std::vector<std::string> out;
    const jsize n = array ? env->GetArrayLength(array) : 0;
    for (jsize i = 0; i < n; ++i) {
        auto s = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        out.push_back(to_string(env, s));
        env->DeleteLocalRef(s);
    }
    return out;
}

// Parallel key and value arrays as pairs.
std::vector<std::pair<std::string, std::string>> to_pairs(JNIEnv* env, jobjectArray keys, jobjectArray values)
{
    const std::vector<std::string> k = to_strings(env, keys), v = to_strings(env, values);
    std::vector<std::pair<std::string, std::string>> out;
    for (size_t i = 0; i < std::min(k.size(), v.size()); ++i)
        out.emplace_back(k[i], v[i]);
    return out;
}

void throw_java(JNIEnv* env, const char* message)
{
    jclass cls = env->FindClass("java/lang/RuntimeException");
    env->ThrowNew(cls, message);
}

// Runs fn and turns C++ exceptions into Java RuntimeExceptions.
template<class Fn, class R = decltype(std::declval<Fn>()())>
R guarded(JNIEnv* env, Fn&& fn, R fallback = R())
{
    try {
        return fn();
    } catch (const std::exception& ex) {
        throw_java(env, ex.what());
    } catch (...) {
        throw_java(env, "Unknown native error");
    }
    return fallback;
}

template<class Fn>
void guarded_void(JNIEnv* env, Fn&& fn)
{
    guarded(env, [&]() { fn(); return 0; }, 0);
}

// JNIEnv for the current thread, attaching it as a daemon when it is a native
// worker thread (progress callbacks may arrive from TBB threads).
JNIEnv* current_env()
{
    JNIEnv* env = nullptr;
    if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED)
        g_vm->AttachCurrentThreadAsDaemon(&env, nullptr);
    return env;
}

} // namespace

extern "C" {

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*)
{
    g_vm = vm;
    return JNI_VERSION_1_6;
}

#define FN(name) Java_io_github_l0gic0l_andslice_engine_NativeEngine_##name

// ------------------------------------------------------------------- profiles

JNIEXPORT void JNICALL FN(init)(JNIEnv* env, jobject, jstring data_dir, jstring resources_dir, jobjectArray bundles)
{
    guarded_void(env, [&] {
        Engine::get().init(to_string(env, data_dir), to_string(env, resources_dir), to_strings(env, bundles));
    });
}

JNIEXPORT void JNICALL FN(loadProfiles)(JNIEnv* env, jobject, jobjectArray bundles)
{
    guarded_void(env, [&] { Engine::get().load_profiles(to_strings(env, bundles)); });
}

JNIEXPORT jstring JNICALL FN(printerForModel)(JNIEnv* env, jobject, jstring model, jstring variant)
{
    return guarded(env, [&] {
        return to_jstring(env, Engine::get().printer_for_model(to_string(env, model), to_string(env, variant)));
    }, (jstring) nullptr);
}

JNIEXPORT jstring JNICALL FN(savePreset)(JNIEnv* env, jobject, jstring type, jstring name, jstring printer, jstring print,
                                        jobjectArray filaments, jobjectArray keys, jobjectArray values)
{
    return guarded(env, [&] {
        return to_jstring(env, Engine::get().save_preset(to_string(env, type), to_string(env, name), to_string(env, printer),
                                                         to_string(env, print), to_strings(env, filaments),
                                                         to_pairs(env, keys, values)));
    }, (jstring) nullptr);
}

JNIEXPORT void JNICALL FN(deletePreset)(JNIEnv* env, jobject, jstring type, jstring name)
{
    guarded_void(env, [&] { Engine::get().delete_preset(to_string(env, type), to_string(env, name)); });
}

JNIEXPORT jstring JNICALL FN(presetsJson)(JNIEnv* env, jobject, jstring printer)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().presets_json(to_string(env, printer))); }, (jstring) nullptr);
}

JNIEXPORT jstring JNICALL FN(configJson)(JNIEnv* env, jobject, jstring printer, jstring print, jobjectArray filaments)
{
    return guarded(env, [&] {
        return to_jstring(env, Engine::get().config_json(to_string(env, printer), to_string(env, print), to_strings(env, filaments)));
    }, (jstring) nullptr);
}

JNIEXPORT jstring JNICALL FN(optionDefsJson)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().option_defs_json()); }, (jstring) nullptr);
}

JNIEXPORT void JNICALL FN(setPrinter)(JNIEnv* env, jobject, jstring printer)
{
    guarded_void(env, [&] { Engine::get().set_printer(to_string(env, printer)); });
}

// ------------------------------------------------------------------- plate

JNIEXPORT void JNICALL FN(setArrangeDistance)(JNIEnv* env, jobject, jfloat mm)
{
    guarded_void(env, [&] { Engine::get().set_arrange_distance(mm); });
}

JNIEXPORT jstring JNICALL FN(addModel)(JNIEnv* env, jobject, jstring path, jstring name)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().add_model(to_string(env, path), to_string(env, name))); }, (jstring) nullptr);
}

JNIEXPORT void JNICALL FN(removeObject)(JNIEnv* env, jobject, jlong id)
{
    guarded_void(env, [&] { Engine::get().remove_object(uint64_t(id)); });
}

JNIEXPORT void JNICALL FN(clearPlate)(JNIEnv* env, jobject)
{
    guarded_void(env, [&] { Engine::get().clear_plate(); });
}

JNIEXPORT jlong JNICALL FN(duplicateObject)(JNIEnv* env, jobject, jlong id)
{
    return guarded(env, [&] { return jlong(Engine::get().duplicate_object(uint64_t(id))); }, jlong(0));
}

JNIEXPORT void JNICALL FN(setTransform)(JNIEnv* env, jobject, jlong id, jdoubleArray t)
{
    guarded_void(env, [&] {
        if (env->GetArrayLength(t) < 8)
            throw std::invalid_argument("transform needs 8 values");
        double values[8];
        env->GetDoubleArrayRegion(t, 0, 8, values);
        Engine::get().set_transform(uint64_t(id), values);
    });
}

static void read_ray(JNIEnv* env, jfloatArray origin, jfloatArray dir, float o[3], float d[3])
{
    if (env->GetArrayLength(origin) < 3 || env->GetArrayLength(dir) < 3)
        throw std::invalid_argument("ray needs 3 components");
    env->GetFloatArrayRegion(origin, 0, 3, o);
    env->GetFloatArrayRegion(dir, 0, 3, d);
}

JNIEXPORT jboolean JNICALL FN(layOnFace)(JNIEnv* env, jobject, jlong id, jfloatArray origin, jfloatArray dir)
{
    return guarded(env, [&] {
        float o[3], d[3];
        read_ray(env, origin, dir, o, d);
        return jboolean(Engine::get().lay_on_face(uint64_t(id), o, d));
    }, jboolean(false));
}

JNIEXPORT jlong JNICALL FN(pick)(JNIEnv* env, jobject, jfloatArray origin, jfloatArray dir)
{
    return guarded(env, [&] {
        float o[3], d[3];
        read_ray(env, origin, dir, o, d);
        return jlong(Engine::get().pick(o, d));
    }, jlong(-1));
}

JNIEXPORT void JNICALL FN(arrange)(JNIEnv* env, jobject)
{
    guarded_void(env, [&] { Engine::get().arrange(); });
}

JNIEXPORT void JNICALL FN(centerObject)(JNIEnv* env, jobject, jlong id)
{
    guarded_void(env, [&] { Engine::get().center_object(uint64_t(id)); });
}

JNIEXPORT jstring JNICALL FN(objectsJson)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().objects_json()); }, (jstring) nullptr);
}

JNIEXPORT void JNICALL FN(select)(JNIEnv* env, jobject, jlong id)
{
    guarded_void(env, [&] { Engine::get().select(int64_t(id)); });
}

JNIEXPORT void JNICALL FN(setExtruder)(JNIEnv* env, jobject, jlong id, jint part, jint extruder)
{
    guarded_void(env, [&] { Engine::get().set_extruder(uint64_t(id), part, extruder); });
}

JNIEXPORT void JNICALL FN(mirrorObject)(JNIEnv* env, jobject, jlong id, jint axis)
{
    guarded_void(env, [&] { Engine::get().mirror_object(uint64_t(id), axis); });
}

JNIEXPORT jstring JNICALL FN(splitObject)(JNIEnv* env, jobject, jlong id, jboolean into_parts)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().split_object(uint64_t(id), into_parts)); }, (jstring) nullptr);
}

JNIEXPORT jstring JNICALL FN(checkPlate)(JNIEnv* env, jobject, jfloat overhang_angle, jboolean supports, jboolean auto_supports)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().check_plate(overhang_angle, supports, auto_supports)); }, (jstring) nullptr);
}

JNIEXPORT jstring JNICALL FN(repairObject)(JNIEnv* env, jobject, jlong id)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().repair_object(uint64_t(id))); }, (jstring) nullptr);
}

JNIEXPORT void JNICALL FN(optimizeOrientation)(JNIEnv* env, jobject, jlong id)
{
    guarded_void(env, [&] { Engine::get().optimize_orientation(uint64_t(id)); });
}

JNIEXPORT void JNICALL FN(scaleToFit)(JNIEnv* env, jobject, jlong id)
{
    guarded_void(env, [&] { Engine::get().scale_to_fit(uint64_t(id)); });
}

JNIEXPORT jstring JNICALL FN(cutObject)(JNIEnv* env, jobject, jlong id, jdouble height, jboolean keep_upper, jboolean keep_lower,
                                       jboolean upper_on_cut)
{
    return guarded(env, [&] {
        return to_jstring(env, Engine::get().cut_object(uint64_t(id), height, keep_upper, keep_lower, upper_on_cut));
    }, (jstring) nullptr);
}

JNIEXPORT jlong JNICALL FN(putText)(JNIEnv* env, jobject, jlong id, jlong previous, jfloatArray points, jintArray sizes, jdouble depth,
                                   jdouble angle, jstring text, jfloatArray origin, jfloatArray dir)
{
    return guarded(env, [&] {
        std::vector<float> p(size_t(env->GetArrayLength(points)));
        env->GetFloatArrayRegion(points, 0, jsize(p.size()), p.data());
        std::vector<jint> n(size_t(env->GetArrayLength(sizes)));
        env->GetIntArrayRegion(sizes, 0, jsize(n.size()), n.data());
        float o[3], d[3];
        env->GetFloatArrayRegion(origin, 0, 3, o);
        env->GetFloatArrayRegion(dir, 0, 3, d);
        return jlong(Engine::get().put_text(uint64_t(id), uint64_t(previous), p, std::vector<int>(n.begin(), n.end()), depth, angle,
                                            to_string(env, text), o, d));
    }, jlong(0));
}

JNIEXPORT jboolean JNICALL FN(removeText)(JNIEnv* env, jobject, jlong id, jlong part)
{
    return guarded(env, [&] { return jboolean(Engine::get().remove_text(uint64_t(id), uint64_t(part))); }, jboolean(false));
}

JNIEXPORT void JNICALL FN(setCutPlane)(JNIEnv* env, jobject, jlong id, jdouble height)
{
    guarded_void(env, [&] { Engine::get().set_cut_plane(uint64_t(id), height); });
}

// values = {x, y, width, depth, brim, height}
JNIEXPORT void JNICALL FN(setWipeTower)(JNIEnv* env, jobject, jboolean visible, jfloatArray values)
{
    guarded_void(env, [&] {
        if (env->GetArrayLength(values) < 6)
            throw std::invalid_argument("wipe tower needs 6 values");
        float v[6];
        env->GetFloatArrayRegion(values, 0, 6, v);
        andslice::WipeTowerShape shape;
        shape.visible = visible;
        shape.x = v[0];
        shape.y = v[1];
        shape.width = v[2];
        shape.depth = v[3];
        shape.brim = v[4];
        shape.height = v[5];
        Engine::get().set_wipe_tower(shape);
    });
}

// {x, y} of the wipe tower, which arranging may have moved.
JNIEXPORT jfloatArray JNICALL FN(wipeTowerPosition)(JNIEnv* env, jobject)
{
    return guarded(env, [&] {
        const andslice::WipeTowerShape shape = Engine::get().wipe_tower();
        const float v[2] = { shape.x, shape.y };
        jfloatArray out = env->NewFloatArray(2);
        env->SetFloatArrayRegion(out, 0, 2, v);
        return out;
    }, (jfloatArray) nullptr);
}

// ------------------------------------------------------------------- calibration

// heights[i] is where gcodes[i] runs.
JNIEXPORT jstring JNICALL FN(addCalibration)(JNIEnv* env, jobject, jstring shape, jint sections, jdouble section_height,
                                            jdoubleArray heights, jobjectArray gcodes)
{
    return guarded(env, [&] {
        const std::vector<std::string> codes = to_strings(env, gcodes);
        std::vector<double> z(size_t(env->GetArrayLength(heights)));
        if (!z.empty())
            env->GetDoubleArrayRegion(heights, 0, jsize(z.size()), z.data());
        std::vector<std::pair<double, std::string>> commands;
        for (size_t i = 0; i < std::min(z.size(), codes.size()); ++i)
            commands.emplace_back(z[i], codes[i]);
        return to_jstring(env, Engine::get().add_calibration(to_string(env, shape), sections, section_height, commands));
    }, (jstring) nullptr);
}

// ------------------------------------------------------------------- layer stops

JNIEXPORT void JNICALL FN(setLayerStops)(JNIEnv* env, jobject, jdoubleArray heights, jobjectArray types, jintArray extruders,
                                         jobjectArray colors)
{
    guarded_void(env, [&] {
        const std::vector<std::string> type = to_strings(env, types), color = to_strings(env, colors);
        const size_t n = std::min({ size_t(env->GetArrayLength(heights)), size_t(env->GetArrayLength(extruders)), type.size(), color.size() });
        std::vector<double> z(n);
        std::vector<jint> extruder(n);
        if (n > 0) {
            env->GetDoubleArrayRegion(heights, 0, jsize(n), z.data());
            env->GetIntArrayRegion(extruders, 0, jsize(n), extruder.data());
        }
        std::vector<andslice::LayerStop> stops;
        for (size_t i = 0; i < n; ++i)
            stops.push_back({ z[i], type[i], extruder[i], color[i] });
        Engine::get().set_layer_stops(stops);
    });
}

JNIEXPORT jstring JNICALL FN(layerStopsJson)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().layer_stops_json()); }, (jstring) nullptr);
}

// ------------------------------------------------------------------- undo

JNIEXPORT void JNICALL FN(pushUndo)(JNIEnv* env, jobject)
{
    guarded_void(env, [&] { Engine::get().push_undo(); });
}

JNIEXPORT jboolean JNICALL FN(undo)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return jboolean(Engine::get().undo()); }, jboolean(false));
}

JNIEXPORT jboolean JNICALL FN(redo)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return jboolean(Engine::get().redo()); }, jboolean(false));
}

JNIEXPORT jstring JNICALL FN(undoStateJson)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().undo_state_json()); }, (jstring) nullptr);
}

// ------------------------------------------------------------------- per-object settings

JNIEXPORT void JNICALL FN(setLayerQuality)(JNIEnv* env, jobject, jlong id, jfloat quality)
{
    guarded_void(env, [&] { Engine::get().set_layer_quality(uint64_t(id), quality); });
}

JNIEXPORT jstring JNICALL FN(objectSettingsJson)(JNIEnv* env, jobject, jlong id)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().object_settings_json(uint64_t(id))); }, (jstring) nullptr);
}

JNIEXPORT void JNICALL FN(setObjectOption)(JNIEnv* env, jobject, jlong id, jdouble range_min, jstring key, jstring value)
{
    guarded_void(env, [&] {
        Engine::get().set_object_option(uint64_t(id), range_min, to_string(env, key), to_string(env, value));
    });
}

JNIEXPORT void JNICALL FN(editHeightRange)(JNIEnv* env, jobject, jlong id, jdouble old_min, jdouble min_z, jdouble max_z)
{
    guarded_void(env, [&] { Engine::get().edit_height_range(uint64_t(id), old_min, min_z, max_z); });
}

// ------------------------------------------------------------------- projects

JNIEXPORT void JNICALL FN(saveProject)(JNIEnv* env, jobject, jstring path, jstring printer, jstring print,
                                      jobjectArray filaments, jobjectArray keys, jobjectArray values)
{
    guarded_void(env, [&] {
        andslice::SliceRequest settings;
        settings.printer   = to_string(env, printer);
        settings.print     = to_string(env, print);
        settings.filaments = to_strings(env, filaments);
        settings.overrides = to_pairs(env, keys, values);
        Engine::get().save_project(to_string(env, path), settings);
    });
}

JNIEXPORT jstring JNICALL FN(openProject)(JNIEnv* env, jobject, jstring path)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().open_project(to_string(env, path))); }, (jstring) nullptr);
}

// ------------------------------------------------------------------- painting

JNIEXPORT jboolean JNICALL FN(paintBegin)(JNIEnv* env, jobject, jlong id, jint mode)
{
    return guarded(env, [&] { return jboolean(Engine::get().paint_begin(uint64_t(id), mode)); }, jboolean(false));
}

// params = {tool, state, radius, sphere (0/1), fill angle, height range, overhang angle}
JNIEXPORT jboolean JNICALL FN(paintAt)(JNIEnv* env, jobject, jfloatArray camera, jfloatArray dir, jfloatArray params,
                                      jboolean continue_stroke)
{
    return guarded(env, [&] {
        if (env->GetArrayLength(params) < 7)
            throw std::invalid_argument("paintAt needs 7 parameters");
        float c[3], d[3], p[7];
        env->GetFloatArrayRegion(camera, 0, 3, c);
        env->GetFloatArrayRegion(dir, 0, 3, d);
        env->GetFloatArrayRegion(params, 0, 7, p);
        andslice::PaintParams pp;
        pp.tool           = int(p[0]);
        pp.state          = int(p[1]);
        pp.radius         = p[2];
        pp.sphere         = p[3] != 0.f;
        pp.fill_angle     = p[4];
        pp.height_range   = p[5];
        pp.overhang_angle = p[6];
        return jboolean(Engine::get().paint_at(c, d, pp, continue_stroke));
    }, jboolean(false));
}

JNIEXPORT jboolean JNICALL FN(paintOverhangs)(JNIEnv* env, jobject, jint state, jfloat angle)
{
    return guarded(env, [&] { return jboolean(Engine::get().paint_overhangs(state, angle)); }, jboolean(false));
}

JNIEXPORT void JNICALL FN(paintHighlightOverhangs)(JNIEnv* env, jobject, jfloat angle)
{
    guarded_void(env, [&] { Engine::get().paint_highlight_overhangs(angle); });
}

JNIEXPORT void JNICALL FN(paintCommit)(JNIEnv* env, jobject)
{
    guarded_void(env, [&] { Engine::get().paint_commit(); });
}

JNIEXPORT void JNICALL FN(paintCancelStroke)(JNIEnv* env, jobject)
{
    guarded_void(env, [&] { Engine::get().paint_cancel_stroke(); });
}

JNIEXPORT jboolean JNICALL FN(paintUndo)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return jboolean(Engine::get().paint_undo()); }, jboolean(false));
}

JNIEXPORT void JNICALL FN(paintClear)(JNIEnv* env, jobject)
{
    guarded_void(env, [&] { Engine::get().paint_clear(); });
}

JNIEXPORT void JNICALL FN(paintEnd)(JNIEnv* env, jobject)
{
    guarded_void(env, [&] { Engine::get().paint_end(); });
}

JNIEXPORT jstring JNICALL FN(paintStateJson)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return to_jstring(env, Engine::get().paint_state_json()); }, (jstring) nullptr);
}

// ------------------------------------------------------------------- slicing

JNIEXPORT jstring JNICALL FN(slice)(JNIEnv* env, jobject, jstring printer, jstring print, jobjectArray filaments,
                                   jobjectArray keys, jobjectArray values, jstring output, jobject listener)
{
    return guarded(env, [&] {
        andslice::SliceRequest req;
        req.printer     = to_string(env, printer);
        req.print       = to_string(env, print);
        req.filaments   = to_strings(env, filaments);
        req.output_path = to_string(env, output);
        const jsize n = env->GetArrayLength(keys);
        for (jsize i = 0; i < n; ++i) {
            auto k = static_cast<jstring>(env->GetObjectArrayElement(keys, i));
            auto v = static_cast<jstring>(env->GetObjectArrayElement(values, i));
            req.overrides.emplace_back(to_string(env, k), to_string(env, v));
            env->DeleteLocalRef(k);
            env->DeleteLocalRef(v);
        }

        jobject global_listener = listener ? env->NewGlobalRef(listener) : nullptr;
        jmethodID on_progress = nullptr;
        if (global_listener) {
            jclass cls = env->GetObjectClass(global_listener);
            on_progress = env->GetMethodID(cls, "onProgress", "(ILjava/lang/String;)V");
        }
        const std::string result = Engine::get().slice(req, [&](int percent, const std::string& message) {
            if (!global_listener || !on_progress)
                return;
            JNIEnv* e = current_env();
            jstring msg = e->NewStringUTF(message.c_str());
            e->CallVoidMethod(global_listener, on_progress, jint(percent), msg);
            if (e->ExceptionCheck())
                e->ExceptionClear();
            e->DeleteLocalRef(msg);
        });
        if (global_listener)
            env->DeleteGlobalRef(global_listener);
        return to_jstring(env, result);
    }, (jstring) nullptr);
}

JNIEXPORT void JNICALL FN(cancelSlice)(JNIEnv*, jobject)
{
    Engine::get().cancel_slice();
}

JNIEXPORT void JNICALL FN(clearPreview)(JNIEnv* env, jobject)
{
    guarded_void(env, [&] { Engine::get().clear_preview(); });
}

// ------------------------------------------------------------------- renderer (GL thread)

JNIEXPORT jstring JNICALL FN(rendererSurfaceCreated)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return to_jstring(env, SceneRenderer::get().on_surface_created()); }, (jstring) nullptr);
}

JNIEXPORT void JNICALL FN(rendererSurfaceChanged)(JNIEnv* env, jobject, jint width, jint height)
{
    guarded_void(env, [&] { SceneRenderer::get().on_surface_changed(width, height); });
}

JNIEXPORT void JNICALL FN(rendererDraw)(JNIEnv* env, jobject, jfloatArray view, jfloatArray projection, jint mode)
{
    guarded_void(env, [&] {
        float v[16], p[16];
        env->GetFloatArrayRegion(view, 0, 16, v);
        env->GetFloatArrayRegion(projection, 0, 16, p);
        SceneRenderer::get().draw(v, p, mode);
    });
}

JNIEXPORT void JNICALL FN(rendererSetPalette)(JNIEnv* env, jobject, jfloatArray colors)
{
    guarded_void(env, [&] {
        constexpr int n = SceneRenderer::PaletteSize * 4;
        if (env->GetArrayLength(colors) < n)
            throw std::invalid_argument("palette needs " + std::to_string(n) + " values");
        float values[n];
        env->GetFloatArrayRegion(colors, 0, n, values);
        SceneRenderer::get().set_palette(values);
    });
}

// RGBA per extruder; an empty array draws objects in the theme color instead.
JNIEXPORT void JNICALL FN(rendererSetExtruderColors)(JNIEnv* env, jobject, jfloatArray colors)
{
    guarded_void(env, [&] {
        std::vector<float> values(size_t(env->GetArrayLength(colors)));
        if (!values.empty())
            env->GetFloatArrayRegion(colors, 0, jsize(values.size()), values.data());
        SceneRenderer::get().set_extruder_colors(values);
    });
}

JNIEXPORT void JNICALL FN(previewSetLayerRange)(JNIEnv* env, jobject, jint first, jint last)
{
    guarded_void(env, [&] { SceneRenderer::get().preview().set_layer_range(uint32_t(first), uint32_t(last)); });
}

JNIEXPORT void JNICALL FN(previewSetView)(JNIEnv* env, jobject, jint first, jint last, jfloat fraction)
{
    guarded_void(env, [&] { SceneRenderer::get().preview().set_view(uint32_t(std::max(first, 0)), uint32_t(std::max(last, 0)), fraction); });
}

JNIEXPORT void JNICALL FN(previewSetLowDetail)(JNIEnv* env, jobject, jboolean low_detail)
{
    guarded_void(env, [&] { SceneRenderer::get().preview().set_low_detail(low_detail); });
}

JNIEXPORT void JNICALL FN(previewSetMoveFraction)(JNIEnv* env, jobject, jfloat fraction)
{
    guarded_void(env, [&] { SceneRenderer::get().preview().set_move_fraction(fraction); });
}

JNIEXPORT void JNICALL FN(previewSetViewType)(JNIEnv* env, jobject, jint type)
{
    guarded_void(env, [&] { SceneRenderer::get().preview().set_view_type(type); });
}

JNIEXPORT void JNICALL FN(previewSetOptionVisible)(JNIEnv* env, jobject, jint option, jboolean visible)
{
    guarded_void(env, [&] { SceneRenderer::get().preview().set_option_visible(option, visible); });
}

JNIEXPORT void JNICALL FN(previewSetRoleVisible)(JNIEnv* env, jobject, jint role, jboolean visible)
{
    guarded_void(env, [&] { SceneRenderer::get().preview().set_role_visible(role, visible); });
}

JNIEXPORT jstring JNICALL FN(previewInfoJson)(JNIEnv* env, jobject)
{
    return guarded(env, [&] { return to_jstring(env, SceneRenderer::get().preview().info_json()); }, (jstring) nullptr);
}

} // extern "C"
