#include <jni.h>
#include <oboe/Oboe.h>
#include <atomic>
#include <cmath>
#include <memory>
#include <mutex>
#include <algorithm>

namespace {
class ToneCallback final : public oboe::AudioStreamCallback {
public:
    std::atomic<float> frequency{0.0f};
    std::atomic<float> velocity{0.0f};
    std::atomic<bool> gate{false};
    float phase = 0.0f;
    float envelope = 0.0f;

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* audioStream, void* audioData, int32_t frames) override {
        auto* out = static_cast<float*>(audioData);
        const float hz = frequency.load(std::memory_order_relaxed);
        const float target = gate.load(std::memory_order_relaxed) ? velocity.load(std::memory_order_relaxed) : 0.0f;
        const float sr = static_cast<float>(audioStream->getSampleRate());
        const float step = hz > 0.0f ? 6.28318530718f * hz / sr : 0.0f;
        for (int32_t i = 0; i < frames; ++i) {
            const float coeff = target > envelope ? 0.0045f : 0.0008f;
            envelope += (target - envelope) * coeff;
            float sample = std::sin(phase) * envelope * 0.22f;
            phase += step;
            if (phase >= 6.28318530718f) phase -= 6.28318530718f;
            out[i * 2] = sample;
            out[i * 2 + 1] = sample;
        }
        return oboe::DataCallbackResult::Continue;
    }
};
std::shared_ptr<oboe::AudioStream> stream;
std::shared_ptr<ToneCallback> callback;
std::mutex streamMutex;

bool startEngine() {
    std::lock_guard<std::mutex> lock(streamMutex);
    if (stream && stream->getState() == oboe::StreamState::Started) return true;
    callback = std::make_shared<ToneCallback>();
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(2)
        ->setSampleRate(48000)
        ->setDataCallback(callback.get());
    oboe::Result result = builder.openStream(stream);
    if (result != oboe::Result::OK || !stream) return false;
    if (stream->getSampleRate() > 0) {
        // Callback uses the stream's actual rate; common Android devices use 48 kHz.
    }
    return stream->requestStart() == oboe::Result::OK;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_gininda_tonemaster_audio_NativeEngine_nativeStart(JNIEnv*, jobject) {
    return startEngine() ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL
Java_com_gininda_tonemaster_audio_NativeEngine_nativeNoteOn(JNIEnv*, jobject, jint midi, jint vel) {
    if (!startEngine() || !callback) return;
    const float hz = 440.0f * std::pow(2.0f, (static_cast<float>(midi) - 69.0f) / 12.0f);
    callback->frequency.store(hz, std::memory_order_relaxed);
    callback->velocity.store(std::clamp(static_cast<float>(vel) / 127.0f, 0.0f, 1.0f), std::memory_order_relaxed);
    callback->gate.store(true, std::memory_order_release);
}
extern "C" JNIEXPORT void JNICALL
Java_com_gininda_tonemaster_audio_NativeEngine_nativeNoteOff(JNIEnv*, jobject, jint) {
    if (callback) callback->gate.store(false, std::memory_order_release);
}
extern "C" JNIEXPORT void JNICALL
Java_com_gininda_tonemaster_audio_NativeEngine_nativeStop(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(streamMutex);
    if (stream) { stream->requestStop(); stream->close(); stream.reset(); }
    callback.reset();
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_gininda_tonemaster_audio_NativeEngine_nativeVersion(JNIEnv* env, jobject) {
    return env->NewStringUTF("ToneMaster native synth 0.2 (Oboe low-latency oscillator)");
}
