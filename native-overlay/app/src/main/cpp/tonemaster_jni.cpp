#include <jni.h>
#include <oboe/Oboe.h>
#include <atomic>
#include <cmath>
#include <memory>
#include <mutex>
#include <algorithm>
#include <array>

namespace {
constexpr int kVoiceCount = 16;
constexpr float kTwoPi = 6.28318530718f;

struct Voice {
    std::atomic<int> midi{-1};
    std::atomic<float> frequency{0.0f};
    std::atomic<float> velocity{0.0f};
    std::atomic<bool> gate{false};
    float phase = 0.0f;
    float envelope = 0.0f;
};

class ToneCallback final : public oboe::AudioStreamCallback {
public:
    std::array<Voice, kVoiceCount> voices;
    std::atomic<unsigned int> nextVoice{0};

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* audioStream, void* audioData, int32_t frames) override {
        auto* out = static_cast<float*>(audioData);
        const float sr = static_cast<float>(audioStream->getSampleRate());
        for (int32_t i = 0; i < frames; ++i) {
            float mixed = 0.0f;
            for (auto& voice : voices) {
                const float target = voice.gate.load(std::memory_order_relaxed)
                    ? voice.velocity.load(std::memory_order_relaxed) : 0.0f;
                const float hz = voice.frequency.load(std::memory_order_relaxed);
                const float coeff = target > voice.envelope ? 0.0045f : 0.0008f;
                voice.envelope += (target - voice.envelope) * coeff;
                if (voice.envelope > 0.0001f && hz > 0.0f) {
                    mixed += std::sin(voice.phase) * voice.envelope;
                    voice.phase += kTwoPi * hz / sr;
                    if (voice.phase >= kTwoPi) voice.phase -= kTwoPi;
                } else if (voice.envelope <= 0.0001f) {
                    voice.envelope = 0.0f;
                }
            }
            // Headroom for simultaneous notes; a gentle limiter avoids hard clipping.
            mixed *= 0.22f / std::sqrt(static_cast<float>(kVoiceCount));
            mixed = std::clamp(mixed, -0.85f, 0.85f);
            out[i * 2] = mixed;
            out[i * 2 + 1] = mixed;
        }
        return oboe::DataCallbackResult::Continue;
    }

    void noteOn(int midi, int velocity) {
        Voice* selected = nullptr;
        for (auto& voice : voices) {
            if (voice.midi.load(std::memory_order_relaxed) == midi) {
                selected = &voice;
                break;
            }
        }
        if (!selected) {
            for (auto& voice : voices) {
                if (!voice.gate.load(std::memory_order_relaxed) &&
                    voice.envelope < 0.002f) {
                    selected = &voice;
                    break;
                }
            }
        }
        if (!selected) selected = &voices[nextVoice.fetch_add(1) % kVoiceCount];
        const float hz = 440.0f * std::pow(2.0f, (static_cast<float>(midi) - 69.0f) / 12.0f);
        selected->midi.store(midi, std::memory_order_relaxed);
        selected->frequency.store(hz, std::memory_order_relaxed);
        selected->velocity.store(std::clamp(static_cast<float>(velocity) / 127.0f, 0.0f, 1.0f), std::memory_order_relaxed);
        selected->gate.store(true, std::memory_order_release);
    }

    void noteOff(int midi) {
        for (auto& voice : voices) {
            if (voice.midi.load(std::memory_order_relaxed) == midi) {
                voice.gate.store(false, std::memory_order_release);
            }
        }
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
    callback->noteOn(midi, vel);
}
extern "C" JNIEXPORT void JNICALL
Java_com_gininda_tonemaster_audio_NativeEngine_nativeNoteOff(JNIEnv*, jobject, jint midi) {
    if (callback) callback->noteOff(midi);
}
extern "C" JNIEXPORT void JNICALL
Java_com_gininda_tonemaster_audio_NativeEngine_nativeStop(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(streamMutex);
    if (stream) { stream->requestStop(); stream->close(); stream.reset(); }
    callback.reset();
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_gininda_tonemaster_audio_NativeEngine_nativeVersion(JNIEnv* env, jobject) {
    return env->NewStringUTF("ToneMaster native synth 0.3 (Oboe low-latency 16-voice test engine)");
}
