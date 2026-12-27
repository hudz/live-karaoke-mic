#include <jni.h>
#include <android/log.h>
#include <oboe/Oboe.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>
#include <memory>

#define LOG_TAG "LiveKaraokeNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
constexpr int32_t kRingCapacity = 2048; // 42.7 ms at 48 kHz; bound queued audio
constexpr int32_t kRingMask = kRingCapacity - 1;

class AudioEngine final : public oboe::AudioStreamDataCallback,
                          public oboe::AudioStreamErrorCallback {
public:
    bool start() {
        if (mRunning.load()) return true;
        mWriteIndex.store(0);
        mReadIndex.store(0);

        oboe::AudioStreamBuilder inputBuilder;
        inputBuilder.setDirection(oboe::Direction::Input)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)
            ->setChannelCount(1)
            ->setFormat(oboe::AudioFormat::Float)
            ->setInputPreset(oboe::InputPreset::VoicePerformance)
            ->setDataCallback(this)
            ->setErrorCallback(this);

        auto result = inputBuilder.openStream(mInputStream);
        if (result != oboe::Result::OK) {
            LOGE("Exclusive input open failed: %s. Retrying shared.", oboe::convertToText(result));
            inputBuilder.setSharingMode(oboe::SharingMode::Shared);
            result = inputBuilder.openStream(mInputStream);
        }
        if (result != oboe::Result::OK || !mInputStream) {
            LOGE("Input stream open failed: %s", oboe::convertToText(result));
            return false;
        }

        const int32_t sampleRate = mInputStream->getSampleRate();
        oboe::AudioStreamBuilder outputBuilder;
        outputBuilder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)
            ->setChannelCount(2)
            ->setSampleRate(sampleRate)
            ->setFormat(oboe::AudioFormat::Float)
            ->setUsage(oboe::Usage::Media)
            ->setDataCallback(this)
            ->setErrorCallback(this);

        result = outputBuilder.openStream(mOutputStream);
        if (result != oboe::Result::OK) {
            LOGE("Exclusive output open failed: %s. Retrying shared.", oboe::convertToText(result));
            outputBuilder.setSharingMode(oboe::SharingMode::Shared);
            result = outputBuilder.openStream(mOutputStream);
        }
        if (result != oboe::Result::OK || !mOutputStream) {
            LOGE("Output stream open failed: %s", oboe::convertToText(result));
            closeStreams();
            return false;
        }

        const int32_t inputBurst = mInputStream->getFramesPerBurst();
        const int32_t outputBurst = mOutputStream->getFramesPerBurst();
        mOutputStream->setBufferSizeInFrames(std::max(1, outputBurst));

        result = mInputStream->requestStart();
        if (result != oboe::Result::OK) {
            LOGE("Input start failed: %s", oboe::convertToText(result));
            closeStreams();
            return false;
        }
        result = mOutputStream->requestStart();
        if (result != oboe::Result::OK) {
            LOGE("Output start failed: %s", oboe::convertToText(result));
            mInputStream->requestStop();
            closeStreams();
            return false;
        }

        mRunning.store(true);
        LOGI("Oboe started: rate=%d inputBurst=%d outputBurst=%d inputAPI=%d outputAPI=%d outputBuffer=%d",
             sampleRate, inputBurst, outputBurst,
             static_cast<int>(mInputStream->getAudioApi()),
             static_cast<int>(mOutputStream->getAudioApi()),
             mOutputStream->getBufferSizeInFrames());
        return true;
    }

    void stop() {
        if (!mInputStream && !mOutputStream) return;
        mRunning.store(false);
        if (mInputStream) mInputStream->requestStop();
        if (mOutputStream) mOutputStream->requestStop();
        closeStreams();
        LOGI("Oboe stopped");
    }

    void setGain(float gain) { mGain.store(std::clamp(gain, 0.0f, 1.5f)); }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream,
                                           void *audioData,
                                           int32_t numFrames) override {
        if (!mRunning.load(std::memory_order_relaxed)) {
            if (stream->getDirection() == oboe::Direction::Output) {
                std::fill_n(static_cast<float *>(audioData),
                            numFrames * stream->getChannelCount(), 0.0f);
            }
            return oboe::DataCallbackResult::Continue;
        }

        if (stream->getDirection() == oboe::Direction::Input) {
            const auto *input = static_cast<const float *>(audioData);
            const float currentGain = mGain.load(std::memory_order_relaxed);
            int32_t write = mWriteIndex.load(std::memory_order_relaxed);
            const int32_t read = mReadIndex.load(std::memory_order_acquire);
            int32_t available = kRingCapacity - (write - read);
            const int32_t framesToWrite = std::min(numFrames, std::max(0, available));
            for (int32_t i = 0; i < framesToWrite; ++i) {
                mRing[(write + i) & kRingMask] = std::clamp(input[i] * currentGain, -1.0f, 1.0f);
            }
            mWriteIndex.store(write + framesToWrite, std::memory_order_release);
        } else {
            auto *output = static_cast<float *>(audioData);
            const int32_t channels = stream->getChannelCount();
            int32_t read = mReadIndex.load(std::memory_order_relaxed);
            const int32_t write = mWriteIndex.load(std::memory_order_acquire);
            const int32_t available = std::max(0, write - read);
            const int32_t framesToRead = std::min(numFrames, available);

            for (int32_t frame = 0; frame < numFrames; ++frame) {
                const float sample = frame < framesToRead ? mRing[(read + frame) & kRingMask] : 0.0f;
                for (int32_t channel = 0; channel < channels; ++channel) {
                    output[frame * channels + channel] = sample;
                }
            }
            mReadIndex.store(read + framesToRead, std::memory_order_release);
        }
        return oboe::DataCallbackResult::Continue;
    }

    void onErrorAfterClose(oboe::AudioStream *, oboe::Result error) override {
        LOGE("Audio stream closed after error: %s", oboe::convertToText(error));
        mRunning.store(false);
    }

    void onErrorBeforeClose(oboe::AudioStream *, oboe::Result error) override {
        LOGE("Audio stream error: %s", oboe::convertToText(error));
    }

private:
    void closeStreams() {
        if (mInputStream) {
            mInputStream->close();
            mInputStream.reset();
        }
        if (mOutputStream) {
            mOutputStream->close();
            mOutputStream.reset();
        }
    }

    std::shared_ptr<oboe::AudioStream> mInputStream;
    std::shared_ptr<oboe::AudioStream> mOutputStream;
    std::array<float, kRingCapacity> mRing{};
    std::atomic<int32_t> mWriteIndex{0};
    std::atomic<int32_t> mReadIndex{0};
    std::atomic<float> mGain{1.0f};
    std::atomic<bool> mRunning{false};
};

AudioEngine gEngine;
}

extern "C" JNIEXPORT void JNICALL
Java_com_hudzaifah_livekaraokemic_NativeAudioEngine_initialize(JNIEnv *, jobject) {}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_hudzaifah_livekaraokemic_NativeAudioEngine_start(JNIEnv *, jobject) {
    return gEngine.start() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_hudzaifah_livekaraokemic_NativeAudioEngine_stop(JNIEnv *, jobject) {
    gEngine.stop();
}

extern "C" JNIEXPORT void JNICALL
Java_com_hudzaifah_livekaraokemic_NativeAudioEngine_setGain(JNIEnv *, jobject, jfloat gain) {
    gEngine.setGain(gain);
}
