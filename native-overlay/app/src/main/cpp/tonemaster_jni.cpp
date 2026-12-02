#include <jni.h>
#include <oboe/Oboe.h>
#include <atomic>
#include <cmath>
#include <memory>
#include <mutex>
#include <algorithm>
#include <array>
#include <vector>
#include <fstream>
#include <cstdint>
#include <cstring>
#include <thread>
#include <chrono>

namespace {
constexpr int kVoiceCount = 32;
constexpr int kVelocityLayerCount = 3;
constexpr int kInstrumentSlotCount = 4;
constexpr float kTwoPi = 6.28318530718f;
struct Sample { int sampleRate = 44100; int rootMidi = 60; int velocityMin = 1; int velocityMax = 127; std::vector<float> data; };
std::array<std::array<std::array<std::atomic<const Sample*>, kVelocityLayerCount>, 128>, kInstrumentSlotCount> gSampleLookup{};
std::array<std::atomic<unsigned int>, 16> gChannelInstrumentMask{};
// V16 performance routing: 0 layers, 1 single, 2 dual, 3 split, 4 main+dual, 5 main+split.
std::array<std::atomic<int>, 16> gChannelPerformanceMode{};
std::array<std::atomic<int>, 16> gChannelSplitPoint{};
std::array<std::atomic<float>, kInstrumentSlotCount> gInstrumentGain{1.0f, 1.0f, 1.0f, 1.0f};
std::array<std::atomic<float>, 16> gChannelGain{1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f};
std::array<std::atomic<const Sample*>, 20> gPadLookup{};
std::atomic<const Sample*> gLoopLookup{nullptr};
std::atomic<uint64_t> gLoopStopRequested{0};
std::atomic<uint64_t> gLoopStopAcknowledged{0};
std::mutex gSampleMutex;
std::vector<std::unique_ptr<Sample>> gOwnedSamples;
constexpr size_t kMaxSingleSampleBytes = 64u * 1024u * 1024u;
constexpr size_t kMaxRetainedSampleBytes = 256u * 1024u * 1024u;
size_t gRetainedSampleBytes = 0;
std::atomic<float> gVibratoDepth{0.0f};
std::atomic<float> gTremoloDepth{0.0f};
std::atomic<float> gMasterLevel{0.85f};
std::atomic<float> gPitchBendSemitones{0.0f};
std::atomic<float> gModWheelAmount{0.0f};
std::array<std::atomic<bool>, 16> gSustain{};

uint16_t u16(const unsigned char* p) { return static_cast<uint16_t>(p[0] | (p[1] << 8)); }
uint32_t u32(const unsigned char* p) { return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) | (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24); }

std::unique_ptr<Sample> readWavSample(const char* path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) return nullptr;
    unsigned char header[12];
    if (!in.read(reinterpret_cast<char*>(header), 12) ||
        std::memcmp(header, "RIFF", 4) != 0 ||
        std::memcmp(header + 8, "WAVE", 4) != 0) return nullptr;

    uint16_t format = 0, channels = 0, bits = 0, blockAlign = 0;
    uint32_t rate = 0;
    std::vector<unsigned char> audioData;
    constexpr uint32_t kMaxWavDataBytes = 64u * 1024u * 1024u;
    constexpr uint32_t kMaxFormatChunkBytes = 4096u;

    while (in) {
        unsigned char chunk[8];
        if (!in.read(reinterpret_cast<char*>(chunk), 8)) break;
        const uint32_t size = u32(chunk + 4);
        if (std::memcmp(chunk, "fmt ", 4) == 0) {
            if (size < 16 || size > kMaxFormatChunkBytes) return nullptr;
            std::vector<unsigned char> fmt(size);
            if (!in.read(reinterpret_cast<char*>(fmt.data()), static_cast<std::streamsize>(size))) return nullptr;
            format = u16(fmt.data());
            channels = u16(fmt.data() + 2);
            rate = u32(fmt.data() + 4);
            blockAlign = u16(fmt.data() + 12);
            bits = u16(fmt.data() + 14);
        } else if (std::memcmp(chunk, "data", 4) == 0) {
            if (size == 0 || size > kMaxWavDataBytes) return nullptr;
            audioData.resize(size);
            if (!in.read(reinterpret_cast<char*>(audioData.data()), static_cast<std::streamsize>(size))) return nullptr;
        } else {
            in.seekg(static_cast<std::streamoff>(size), std::ios::cur);
            if (!in) return nullptr;
        }
        if (size & 1u) {
            in.seekg(1, std::ios::cur);
            if (!in) return nullptr;
        }
        if (!audioData.empty() && format != 0) break;
    }

    const bool integerPcm = format == 1 && (bits == 16 || bits == 24 || bits == 32);
    const bool floatPcm = format == 3 && bits == 32;
    if ((!integerPcm && !floatPcm) || (channels != 1 && channels != 2) ||
        rate == 0 || rate > 384000 || audioData.empty()) return nullptr;

    const size_t bytesPerSample = bits / 8;
    const size_t bytesPerFrame = bytesPerSample * channels;
    if (bytesPerFrame == 0 || blockAlign != bytesPerFrame ||
        audioData.size() % bytesPerFrame != 0) return nullptr;

    const size_t frames = audioData.size() / bytesPerFrame;
    auto sample = std::make_unique<Sample>();
    sample->sampleRate = static_cast<int>(rate);
    sample->data.resize(frames);

    auto decode = [&](const unsigned char* p) -> float {
        if (format == 3) {
            const uint32_t raw = u32(p);
            float value = 0.0f;
            std::memcpy(&value, &raw, sizeof(value));
            return std::isfinite(value) ? std::clamp(value, -1.0f, 1.0f) : 0.0f;
        }
        if (bits == 16) {
            return static_cast<float>(static_cast<int16_t>(u16(p))) / 32768.0f;
        }
        if (bits == 24) {
            const uint32_t raw = static_cast<uint32_t>(p[0]) |
                (static_cast<uint32_t>(p[1]) << 8) |
                (static_cast<uint32_t>(p[2]) << 16);
            const int32_t value = (raw & 0x800000u)
                ? static_cast<int32_t>(raw | 0xFF000000u)
                : static_cast<int32_t>(raw);
            return static_cast<float>(value) / 8388608.0f;
        }
        const int32_t value = static_cast<int32_t>(u32(p));
        return static_cast<float>(static_cast<double>(value) / 2147483648.0);
    };

    for (size_t frame = 0; frame < frames; ++frame) {
        const unsigned char* frameData = audioData.data() + frame * bytesPerFrame;
        const float left = decode(frameData);
        sample->data[frame] = channels == 2
            ? (left + decode(frameData + bytesPerSample)) * 0.5f
            : left;
    }
    return sample;
}

struct Voice {
    int midi = -1;
    int channel = 0;
    int instrumentSlot = 0;
    float frequency = 0.0f;
    float velocity = 0.0f;
    bool gate = false;
    bool keyDown = false;
    const Sample* sample = nullptr;
    bool usesSample = false;
    double samplePosition = 0.0;
    double sampleStep = 1.0;
    float phase = 0.0f;
    float envelope = 0.0f;
};
enum class CommandType : int { NoteOn = 1, NoteOff = 2, PadTrigger = 3, LoopStart = 4, LoopStop = 5, Sustain = 6, PadTriggerQuantized = 7 };
struct AudioCommand { CommandType type; int midi; int velocity; int channel = 0; uint64_t token = 0; };
class CommandQueue {
    static constexpr size_t kCapacity = 1024;
    struct Slot { std::atomic<size_t> sequence{0}; AudioCommand command{}; };
    std::array<Slot, kCapacity> slots{};
    std::atomic<size_t> enqueuePosition{0};
    size_t dequeuePosition = 0;
public:
    CommandQueue() { for (size_t i = 0; i < kCapacity; ++i) slots[i].sequence.store(i, std::memory_order_relaxed); }
    bool push(const AudioCommand& command) {
        size_t pos = enqueuePosition.load(std::memory_order_relaxed);
        for (;;) {
            Slot& slot = slots[pos % kCapacity];
            const size_t seq = slot.sequence.load(std::memory_order_acquire);
            const intptr_t diff = static_cast<intptr_t>(seq) - static_cast<intptr_t>(pos);
            if (diff == 0) {
                if (enqueuePosition.compare_exchange_weak(pos, pos + 1, std::memory_order_relaxed)) {
                    slot.command = command;
                    slot.sequence.store(pos + 1, std::memory_order_release);
                    return true;
                }
            } else if (diff < 0) return false;
            else pos = enqueuePosition.load(std::memory_order_relaxed);
        }
    }
    bool pop(AudioCommand& command) {
        Slot& slot = slots[dequeuePosition % kCapacity];
        const size_t seq = slot.sequence.load(std::memory_order_acquire);
        const intptr_t diff = static_cast<intptr_t>(seq) - static_cast<intptr_t>(dequeuePosition + 1);
        if (diff != 0) return false;
        command = slot.command;
        slot.sequence.store(dequeuePosition + kCapacity, std::memory_order_release);
        ++dequeuePosition;
        return true;
    }
};

class ToneCallback final : public oboe::AudioStreamCallback {
public:
    std::array<Voice, kVoiceCount> voices;
    std::atomic<unsigned int> nextVoice{0};
    CommandQueue commands;
    // If a saturated command queue drops a release, force a safe voice release on the audio thread.
    std::atomic<bool> emergencyAllNotesOff{false};
    float modulationPhase = 0.0f;
    struct PadVoice { const Sample* sample = nullptr; double position = 0.0; bool playing = false; };
    std::array<PadVoice, 20> pads{};
    std::array<uint64_t, 20> scheduledPadFrames{};
    std::array<bool, 20> scheduledPadActive{};
    uint64_t audioFrameClock = 0;
    const Sample* loopSample = nullptr;
    double loopPosition = 0.0;
    bool loopPlaying = false;

    void startVoiceForSlot(int midi, int velocity, int channel, int instrumentSlot) {
        if (channel < 0 || channel > 15) return;
        Voice* selected = nullptr;
        for (auto& voice : voices) if (voice.midi == midi && voice.channel == channel && voice.instrumentSlot == instrumentSlot) { selected = &voice; break; }
        if (!selected) for (auto& voice : voices) if (!voice.gate) { selected = &voice; break; }
        if (!selected) selected = &voices[nextVoice.fetch_add(1, std::memory_order_relaxed) % kVoiceCount];
        selected->midi = midi;
        selected->channel = channel;
        selected->frequency = 440.0f * std::pow(2.0f, (static_cast<float>(midi) - 69.0f) / 12.0f);
        selected->velocity = std::clamp(static_cast<float>(velocity) / 127.0f, 0.0f, 1.0f);
        selected->instrumentSlot = instrumentSlot;
        auto sampleForNote = [&](int note) -> const Sample* {
            if (note < 0 || note > 127) return nullptr;
            for (int layer = 0; layer < kVelocityLayerCount; ++layer) {
                const Sample* candidate = gSampleLookup[instrumentSlot][note][layer].load(std::memory_order_acquire);
                if (candidate && velocity >= candidate->velocityMin && velocity <= candidate->velocityMax) return candidate;
            }
            return nullptr;
        };
        selected->sample = sampleForNote(midi);
        if (!selected->sample) {
            int bestDistance = 1000;
            for (int candidate = 0; candidate <= 127; ++candidate) {
                const Sample* available = sampleForNote(candidate);
                if (available) {
                    const int distance = std::abs(candidate - midi);
                    if (distance < bestDistance) { bestDistance = distance; selected->sample = available; }
                }
            }
        }
        // Empty secondary slots stay silent instead of adding the synth fallback.
        if (!selected->sample && instrumentSlot != 0) {
            selected->gate = false;
            selected->keyDown = false;
            return;
        }
        selected->usesSample = selected->sample != nullptr;
        selected->samplePosition = 0.0;
        selected->sampleStep = selected->sample ? std::pow(2.0, (static_cast<double>(midi) - selected->sample->rootMidi) / 12.0) : 1.0;
        selected->keyDown = true;
        selected->gate = true;
    }
    void startVoice(int midi, int velocity, int channel) {
        if (channel < 0 || channel > 15) return;
        unsigned int mask = gChannelInstrumentMask[channel].load(std::memory_order_acquire);
        if (mask == 0) mask = 1u;
        int selected[kInstrumentSlotCount] = {-1, -1, -1, -1};
        int count = 0;
        for (int slot = 0; slot < kInstrumentSlotCount; ++slot) if (mask & (1u << slot)) selected[count++] = slot;
        const int mode = gChannelPerformanceMode[channel].load(std::memory_order_acquire);
        const int split = gChannelSplitPoint[channel].load(std::memory_order_acquire);
        unsigned int routed = mask;
        auto first = count > 0 ? selected[0] : 0;
        auto second = count > 1 ? selected[1] : first;
        auto third = count > 2 ? selected[2] : second;
        switch (mode) {
            case 1: routed = 1u << first; break;                                      // single
            case 2: routed = (1u << first) | (1u << second); break;                   // dual
            case 3: routed = 1u << (midi < split ? first : second); break;            // split
            case 4: routed = (1u << first) | (1u << second) | (1u << third); break;   // main + dual
            case 5: routed = (1u << first) | (1u << (midi < split ? second : third)); break; // main + split
            default:
                if (count > 2 && (mask & (1u << selected[2])) && midi < split)
                    routed = 1u << selected[2];
                else routed = mask & 0x3u;
                if (routed == 0) routed = mask;
                break;
        }
        for (int slot = 0; slot < kInstrumentSlotCount; ++slot) {
            if ((routed & (1u << slot)) != 0) startVoiceForSlot(midi, velocity, channel, slot);
        }
    }
    void releaseVoice(int midi, int channel) {
        if (channel < 0 || channel > 15) return;
        for (auto& voice : voices) {
            if (voice.midi == midi && voice.channel == channel) {
                voice.keyDown = false;
                if (!gSustain[channel].load(std::memory_order_relaxed)) voice.gate = false;
            }
        }
    }
    void applySustain(int channel, bool enabled) {
        if (channel < 0 || channel > 15) return;
        gSustain[channel].store(enabled, std::memory_order_relaxed);
        if (!enabled) for (auto& voice : voices) {
            if (voice.channel == channel && !voice.keyDown) voice.gate = false;
        }
    }
    void setSustain(int channel, bool enabled) {
        if (channel < 0 || channel > 15) return;
        if (!commands.push({CommandType::Sustain, 0, enabled ? 1 : 0, channel}) && !enabled)
            emergencyAllNotesOff.store(true, std::memory_order_release);
    }
    void setSustainAll(bool enabled) {
        for (int channel = 0; channel < 16; ++channel) setSustain(channel, enabled);
    }
    void drainCommands(float sampleRate) {
        AudioCommand command{};
        while (commands.pop(command)) {
            if (command.type == CommandType::NoteOn) startVoice(command.midi, command.velocity, command.channel);
            else if (command.type == CommandType::NoteOff) releaseVoice(command.midi, command.channel);
            else if (command.type == CommandType::Sustain) applySustain(command.channel, command.velocity != 0);
            else if (command.type == CommandType::PadTrigger && command.midi >= 0 && command.midi < 20) { auto& pad = pads[command.midi]; pad.sample = gPadLookup[command.midi].load(std::memory_order_acquire); pad.position = 0.0; pad.playing = pad.sample != nullptr; }
            else if (command.type == CommandType::PadTriggerQuantized && command.midi >= 0 && command.midi < 20) {
                const int bpm = std::clamp(command.velocity, 40, 240);
                const uint64_t framesPerBeat = static_cast<uint64_t>(std::max(1.0, static_cast<double>(sampleRate) * 60.0 / bpm));
                scheduledPadFrames[command.midi] = ((audioFrameClock / framesPerBeat) + 1u) * framesPerBeat;
                scheduledPadActive[command.midi] = true;
            }
            else if (command.type == CommandType::LoopStart) { loopSample = gLoopLookup.load(std::memory_order_acquire); loopPosition = 0.0; loopPlaying = loopSample != nullptr; }
            else if (command.type == CommandType::LoopStop) {
                loopPlaying = false;
                loopPosition = 0.0;
                loopSample = nullptr;
                if (command.token > 0) {
                    gLoopStopAcknowledged.store(command.token, std::memory_order_release);
                }
            }
        }
        if (emergencyAllNotesOff.exchange(false, std::memory_order_acq_rel)) {
            for (auto& voice : voices) { voice.gate = false; voice.keyDown = false; }
            for (int channel = 0; channel < 16; ++channel)
                gSustain[channel].store(false, std::memory_order_relaxed);
        }
    }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* audioStream, void* audioData, int32_t frames) override {
        auto* out = static_cast<float*>(audioData);
        const float sr = static_cast<float>(audioStream->getSampleRate());
        const float vibrato = gVibratoDepth.load(std::memory_order_relaxed) * gModWheelAmount.load(std::memory_order_relaxed);
        const float pitchBend = gPitchBendSemitones.load(std::memory_order_relaxed);
        const double bendRatio = std::pow(2.0, static_cast<double>(pitchBend) / 12.0);
        const float tremolo = gTremoloDepth.load(std::memory_order_relaxed);
        const float master = gMasterLevel.load(std::memory_order_relaxed);
        drainCommands(sr);
        for (int32_t i = 0; i < frames; ++i) {
            for (int padIndex = 0; padIndex < 20; ++padIndex) {
                if (scheduledPadActive[padIndex] && audioFrameClock >= scheduledPadFrames[padIndex]) {
                    auto& scheduledPad = pads[padIndex];
                    scheduledPad.sample = gPadLookup[padIndex].load(std::memory_order_acquire);
                    scheduledPad.position = 0.0;
                    scheduledPad.playing = scheduledPad.sample != nullptr;
                    scheduledPadActive[padIndex] = false;
                }
            }
            const float lfo = std::sin(modulationPhase);
            modulationPhase += kTwoPi * 5.0f / sr;
            if (modulationPhase >= kTwoPi) modulationPhase -= kTwoPi;
            float mixed = 0.0f;
            for (auto& voice : voices) {
                const float target = voice.gate ? voice.velocity : 0.0f;
                const float coeff = target > voice.envelope ? 0.0045f : 0.0008f;
                voice.envelope += (target - voice.envelope) * coeff;
                if (voice.envelope > 0.0001f) {
                    if (voice.usesSample) {
                        if (voice.sample && !voice.sample->data.empty()) {
                            const auto& data = voice.sample->data;
                            const size_t index = static_cast<size_t>(voice.samplePosition);
                            if (index + 1 < data.size()) {
                                const float frac = static_cast<float>(voice.samplePosition - static_cast<double>(index));
                                const float a = data[index], b = data[index + 1];
                                mixed += (a + (b - a) * frac) * voice.envelope * gInstrumentGain[voice.instrumentSlot].load(std::memory_order_relaxed) * gChannelGain[voice.channel].load(std::memory_order_relaxed);
                                const double vibratoRatio = std::pow(2.0, (static_cast<double>(lfo * vibrato * 1.0f)) / 12.0);
                                voice.samplePosition += (static_cast<double>(voice.sample->sampleRate) / sr) * voice.sampleStep * bendRatio * vibratoRatio;
                            } else {
                                voice.sample = nullptr;
                            }
                        } else {
                            voice.sample = nullptr;
                        }
                    } else {
                        const float hz = voice.frequency * static_cast<float>(bendRatio) * std::pow(2.0f, (lfo * vibrato * 0.5f) / 12.0f);
                        if (hz > 0.0f) {
                            mixed += std::sin(voice.phase) * voice.envelope * gInstrumentGain[voice.instrumentSlot].load(std::memory_order_relaxed) * gChannelGain[voice.channel].load(std::memory_order_relaxed);
                            voice.phase += kTwoPi * hz / sr;
                            if (voice.phase >= kTwoPi) voice.phase -= kTwoPi;
                        }
                    }
                } else if (voice.envelope <= 0.0001f) {
                    voice.envelope = 0.0f;
                    voice.sample = nullptr;
                    voice.usesSample = false;
                }
            }
            for (auto& pad : pads) {
                if (pad.playing && pad.sample && !pad.sample->data.empty()) {
                    const auto& data = pad.sample->data;
                    const size_t pi = static_cast<size_t>(pad.position);
                    if (pi < data.size()) { mixed += data[pi] * 0.8f; pad.position += static_cast<double>(pad.sample->sampleRate) / sr; }
                    else { pad.playing = false; pad.sample = nullptr; }
                }
            }
            if (loopPlaying && loopSample && !loopSample->data.empty()) {
                const auto& loopData = loopSample->data;
                const size_t li = static_cast<size_t>(loopPosition);
                if (li < loopData.size()) mixed += loopData[li] * 0.65f;
                loopPosition += static_cast<double>(loopSample->sampleRate) / sr;
                if (loopPosition >= static_cast<double>(loopData.size())) loopPosition = std::fmod(loopPosition, static_cast<double>(loopData.size()));
            }
            const float tremoloGain = 1.0f - (tremolo * 0.5f) * (0.5f + 0.5f * lfo);
            mixed *= (0.22f / std::sqrt(static_cast<float>(kVoiceCount))) * master * tremoloGain;
            mixed = std::clamp(mixed, -0.85f, 0.85f);
            out[i * 2] = mixed; out[i * 2 + 1] = mixed;
            ++audioFrameClock;
        }
        return oboe::DataCallbackResult::Continue;
    }

    void noteOn(int midi, int velocity, int channel = 0) {
        if (midi < 0 || midi > 127 || channel < 0 || channel > 15) return;
        commands.push({CommandType::NoteOn, midi, velocity, channel});
    }
    void noteOff(int midi, int channel = 0) {
        if (midi < 0 || midi > 127 || channel < 0 || channel > 15) return;
        if (!commands.push({CommandType::NoteOff, midi, 0, channel}))
            emergencyAllNotesOff.store(true, std::memory_order_release);
    }
    void triggerPad(int pad) { if (pad >= 0 && pad < 20) commands.push({CommandType::PadTrigger, pad, 127}); }
    void triggerPadQuantized(int pad, int bpm) { if (pad >= 0 && pad < 20 && bpm >= 40 && bpm <= 240) commands.push({CommandType::PadTriggerQuantized, pad, bpm}); }
    bool setLoopPlaying(bool playing, uint64_t token = 0) {
        return commands.push({playing ? CommandType::LoopStart : CommandType::LoopStop, 0, 0, 0, token});
    }
};

const Sample* retainSample(std::unique_ptr<Sample> sample) {
    if (!sample) return nullptr;
    const size_t bytes = sample->data.size() * sizeof(float);
    std::lock_guard<std::mutex> lock(gSampleMutex);
    if (bytes == 0 || bytes > kMaxSingleSampleBytes ||
        gRetainedSampleBytes > kMaxRetainedSampleBytes - bytes) return nullptr;
    const Sample* raw = sample.get();
    gOwnedSamples.push_back(std::move(sample));
    gRetainedSampleBytes += bytes;
    return raw;
}

std::shared_ptr<oboe::AudioStream> stream;
std::shared_ptr<ToneCallback> callback;
std::mutex streamMutex;
bool startEngine() {
    std::lock_guard<std::mutex> lock(streamMutex);
    if (stream && stream->getState() == oboe::StreamState::Started) return true;
    callback = std::make_shared<ToneCallback>();
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Shared)->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(2)->setSampleRate(48000)->setDataCallback(callback.get());
    oboe::Result result = builder.openStream(stream);
    if (result != oboe::Result::OK || !stream) return false;
    return stream->requestStart() == oboe::Result::OK;
}
}

bool loadInstrumentSample(JNIEnv* env, jint slot, jint midi, jstring path, jint layer, jint velocityMin, jint velocityMax) {
    if (slot < 0 || slot >= kInstrumentSlotCount || midi < 0 || midi > 127 || !path || layer < 0 || layer >= kVelocityLayerCount ||
        velocityMin < 1 || velocityMax > 127 || velocityMin > velocityMax) return false;
    const char* chars = env->GetStringUTFChars(path, nullptr);
    if (!chars) return false;
    auto sample = readWavSample(chars);
    env->ReleaseStringUTFChars(path, chars);
    if (!sample) return false;
    sample->rootMidi = midi;
    sample->velocityMin = velocityMin;
    sample->velocityMax = velocityMax;
    const Sample* raw = retainSample(std::move(sample));
    if (!raw) return false;
    gSampleLookup[slot][midi][layer].store(raw, std::memory_order_release);
    return true;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeStart(JNIEnv*, jobject) { return startEngine() ? JNI_TRUE : JNI_FALSE; }
extern "C" JNIEXPORT jboolean JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeLoadSample(JNIEnv* env, jobject, jint midi, jstring path) {
    return loadInstrumentSample(env, 0, midi, path, 0, 1, 127) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeLoadSampleLayer(JNIEnv* env, jobject, jint midi, jstring path, jint layer, jint velocityMin, jint velocityMax) {
    return loadInstrumentSample(env, 0, midi, path, layer, velocityMin, velocityMax) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeLoadSampleLayerForSlot(JNIEnv* env, jobject, jint slot, jint midi, jstring path, jint layer, jint velocityMin, jint velocityMax) {
    return loadInstrumentSample(env, slot, midi, path, layer, velocityMin, velocityMax) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetChannelInstrument(JNIEnv*, jobject, jint channel, jint slot) {
    if (channel < 0 || channel > 15 || slot < 0 || slot >= kInstrumentSlotCount) return;
    gChannelInstrumentMask[channel].store(1u << slot, std::memory_order_release);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetChannelInstrumentMask(JNIEnv*, jobject, jint channel, jint mask) {
    if (channel < 0 || channel > 15 || mask < 0 || (mask & ~((1 << kInstrumentSlotCount) - 1)) != 0) return;
    gChannelInstrumentMask[channel].store(static_cast<unsigned int>(mask), std::memory_order_release);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetChannelPerformanceMode(JNIEnv*, jobject, jint channel, jint mode, jint splitPoint) {
    if (channel < 0 || channel > 15 || mode < 0 || mode > 5 || splitPoint < 24 || splitPoint > 96) return;
    gChannelPerformanceMode[channel].store(mode, std::memory_order_release);
    gChannelSplitPoint[channel].store(splitPoint, std::memory_order_release);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetInstrumentGain(JNIEnv*, jobject, jint slot, jfloat gain) {
    if (slot < 0 || slot >= kInstrumentSlotCount || !std::isfinite(gain)) return;
    gInstrumentGain[slot].store(std::clamp(gain, 0.0f, 1.0f), std::memory_order_release);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetChannelGain(JNIEnv*, jobject, jint channel, jfloat gain) {
    if (channel < 0 || channel > 15 || !std::isfinite(gain)) return;
    gChannelGain[channel].store(std::clamp(gain, 0.0f, 1.5f), std::memory_order_release);
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeLoadLoop(JNIEnv* env, jobject, jstring path) {
    if (!path) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(path, nullptr);
    if (!chars) return JNI_FALSE;
    auto sample = readWavSample(chars);
    env->ReleaseStringUTFChars(path, chars);
    if (!sample) return JNI_FALSE;

    const size_t newBytes = sample->data.size() * sizeof(float);
    if (newBytes == 0 || newBytes > kMaxSingleSampleBytes || !startEngine()) return JNI_FALSE;

    std::shared_ptr<ToneCallback> target;
    {
        std::lock_guard<std::mutex> lock(streamMutex);
        target = callback;
    }
    if (!target) return JNI_FALSE;

    // The audio callback must stop reading the old buffer before its memory is released.
    const uint64_t ticket = gLoopStopRequested.fetch_add(1, std::memory_order_relaxed) + 1;
    if (!target->setLoopPlaying(false, ticket)) return JNI_FALSE;
    bool acknowledged = false;
    for (int attempt = 0; attempt < 500; ++attempt) {
        if (gLoopStopAcknowledged.load(std::memory_order_acquire) >= ticket) {
            acknowledged = true;
            break;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    if (!acknowledged) return JNI_FALSE;

    const Sample* previous = gLoopLookup.exchange(nullptr, std::memory_order_acq_rel);
    std::lock_guard<std::mutex> lock(gSampleMutex);
    size_t previousBytes = 0;
    auto previousIt = previous ? std::find_if(gOwnedSamples.begin(), gOwnedSamples.end(),
        [previous](const std::unique_ptr<Sample>& owned) { return owned.get() == previous; })
        : gOwnedSamples.end();
    if (previousIt != gOwnedSamples.end()) previousBytes = (*previousIt)->data.size() * sizeof(float);
    const size_t retainedWithoutPrevious = gRetainedSampleBytes >= previousBytes
        ? gRetainedSampleBytes - previousBytes : 0;
    if (retainedWithoutPrevious > kMaxRetainedSampleBytes - newBytes) {
        gLoopLookup.store(previous, std::memory_order_release);
        return JNI_FALSE;
    }
    if (previousIt != gOwnedSamples.end()) gOwnedSamples.erase(previousIt);
    gRetainedSampleBytes = retainedWithoutPrevious;
    const Sample* raw = sample.get();
    gOwnedSamples.push_back(std::move(sample));
    gRetainedSampleBytes += newBytes;
    gLoopLookup.store(raw, std::memory_order_release);
    return JNI_TRUE;
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetLoopPlaying(JNIEnv*, jobject, jboolean playing) {
    if (!startEngine()) return;
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->setLoopPlaying(playing == JNI_TRUE);
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeLoadPad(JNIEnv* env, jobject, jint pad, jstring path) {
    if (pad < 0 || pad >= 20 || !path) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(path, nullptr);
    if (!chars) return JNI_FALSE;
    auto sample = readWavSample(chars);
    env->ReleaseStringUTFChars(path, chars);
    if (!sample) return JNI_FALSE;
    const Sample* raw = retainSample(std::move(sample));
    if (!raw) return JNI_FALSE;
    gPadLookup[pad].store(raw, std::memory_order_release);
    return JNI_TRUE;
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeTriggerPad(JNIEnv*, jobject, jint pad) {
    if (!startEngine()) return;
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->triggerPad(pad);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeTriggerPadQuantized(JNIEnv*, jobject, jint pad, jint bpm) {
    if (!startEngine()) return;
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->triggerPadQuantized(pad, bpm);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeNoteOn(JNIEnv*, jobject, jint midi, jint vel) {
    if (!startEngine()) return;
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->noteOn(midi, vel);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeNoteOff(JNIEnv*, jobject, jint midi) {
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->noteOff(midi, 0);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeNoteOnChannel(JNIEnv*, jobject, jint midi, jint velocity, jint channel) {
    if (!startEngine()) return;
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->noteOn(midi, velocity, channel);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeNoteOffChannel(JNIEnv*, jobject, jint midi, jint channel) {
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->noteOff(midi, channel);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeStop(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(streamMutex);
    if (stream) { stream->requestStop(); stream->close(); stream.reset(); }
    callback.reset();
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetSustain(JNIEnv*, jobject, jboolean enabled) {
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->setSustainAll(enabled == JNI_TRUE);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetSustainChannel(JNIEnv*, jobject, jint channel, jboolean enabled) {
    if (channel < 0 || channel > 15) return;
    std::shared_ptr<ToneCallback> target;
    { std::lock_guard<std::mutex> lock(streamMutex); target = callback; }
    if (target) target->setSustain(channel, enabled == JNI_TRUE);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetModulation(JNIEnv*, jobject, jfloat vibrato, jfloat tremolo, jfloat master) {
    gVibratoDepth.store(std::clamp(vibrato, 0.0f, 1.0f), std::memory_order_relaxed);
    gTremoloDepth.store(std::clamp(tremolo, 0.0f, 1.0f), std::memory_order_relaxed);
    gMasterLevel.store(std::clamp(master, 0.0f, 1.0f), std::memory_order_relaxed);
}
extern "C" JNIEXPORT void JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeSetPerformanceControls(JNIEnv*, jobject, jfloat pitchBendSemitones, jfloat modWheelAmount) {
    gPitchBendSemitones.store(std::clamp(pitchBendSemitones, -2.0f, 2.0f), std::memory_order_relaxed);
    gModWheelAmount.store(std::clamp(modWheelAmount, 0.0f, 1.0f), std::memory_order_relaxed);
}
extern "C" JNIEXPORT jstring JNICALL Java_com_gininda_tonemaster_audio_NativeEngine_nativeVersion(JNIEnv* env, jobject) {
    return env->NewStringUTF("ToneMaster native sample engine 0.4 (Oboe low-latency WAV playback)");
}
