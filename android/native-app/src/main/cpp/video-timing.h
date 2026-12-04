#pragma once
#include <algorithm>
#include <array>
#include <chrono>
#include <cstddef>
#include <cstdint>
#include <mutex>

class VideoTiming {
public:
    enum Stage : std::size_t {
        SendPacket, ReceiveFrame, ConvertRgba, ComposeCpu, CopyDesktop, CopyWindow,
        GpuUpload, GpuCompose, EglSwap, WindowLock, WindowPost, GpuExecution, StageCount
    };
    static constexpr std::size_t ValuesPerStage = 5;
    using Report = std::array<int64_t, StageCount * ValuesPerStage>;

    class Scope {
    public:
        Scope(VideoTiming& timing, Stage stage)
            : timing_(timing), stage_(stage), start_(Clock::now()) {}
        Scope(const Scope&) = delete;
        Scope& operator=(const Scope&) = delete;
        ~Scope() {
            const auto elapsed = std::chrono::duration_cast<std::chrono::nanoseconds>(
                Clock::now() - start_).count();
            timing_.observe(stage_, elapsed);
        }
    private:
        using Clock = std::chrono::steady_clock;
        VideoTiming& timing_;
        Stage stage_;
        Clock::time_point start_;
    };

    void recordGpuExecution(int64_t ns) { if(ns>0)observe(GpuExecution,ns); }

    Report drain() {
        std::array<Sample, StageCount> samples;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            samples = samples_;
            samples_ = {};
        }
        Report report{};
        for (std::size_t i = 0; i < samples.size(); ++i) {
            const auto& sample = samples[i];
            if (!sample.count) continue;
            const std::size_t offset = i * ValuesPerStage;
            report[offset] = sample.count;
            report[offset + 1] = sample.sum / sample.count;
            report[offset + 2] = sample.max;
            report[offset + 3] = percentile(sample, 95);
            report[offset + 4] = percentile(sample, 99);
        }
        return report;
    }

private:
    // 0.25 ms buckets through 32 ms. The overflow bucket reports the sampled
    // maximum as an upper bound, so a stalled swap is not cut off at 32 ms.
    static constexpr int64_t BucketNs = 250000;
    static constexpr std::size_t Buckets = 129;
    struct Sample {
        int64_t count = 0, sum = 0, max = 0;
        std::array<int64_t, Buckets> histogram{};
    };

    void observe(Stage stage, int64_t ns) {
        std::lock_guard<std::mutex> lock(mutex_);
        auto& sample = samples_[stage];
        ++sample.count;
        sample.sum += ns;
        sample.max = std::max(sample.max, ns);
        const auto bucket = std::min<std::size_t>(ns / BucketNs, Buckets - 1);
        ++sample.histogram[bucket];
    }

    static int64_t percentile(const Sample& sample, int percentage) {
        int64_t rank = (sample.count * percentage + 99) / 100;
        for (std::size_t i = 0; i < Buckets - 1; ++i) {
            rank -= sample.histogram[i];
            if (rank <= 0) return std::min(sample.max, int64_t(i + 1) * BucketNs);
        }
        return sample.max;
    }

    std::mutex mutex_;
    std::array<Sample, StageCount> samples_{};
};
