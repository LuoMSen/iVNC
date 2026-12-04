/* Stateful HEVC decoder and stripe compositor. FFmpeg remains a replaceable LGPL dependency. */
#pragma once
#include <android/native_window.h>
#include <cstdint>
#include <array>
#include <mutex>
#include <atomic>
#include <vector>
#include "gpu-stripe-mailbox.h"
#include "gpu-renderer.h"
#include "video-timing.h"
extern "C" {
#include <libavcodec/avcodec.h>
#include <libswscale/swscale.h>
}

/** Owns one low-latency stream and paints complete striped pictures to a Surface. */
class VideoDecoder {
public:
    VideoDecoder(int width, int height, int stripes, bool tripleBuffer = false, int threads = 0, bool gpuRequested = false);
    ~VideoDecoder();
    bool valid() const { return codec_ != nullptr; }
    int bufferCount() const { return tripleBuffered_ ? 3 : 2; }
    int renderStatus() const { return renderStatus_.load(); }
    std::array<int, 6> decoderInfo() const;
    void setWindow(ANativeWindow* window);
    // Low 16 bits count decoded stripes; bit 16 means a complete picture was presented.
    int decode(const uint8_t* bytes, int size, int64_t timestamp, int stripe, bool render = true);
    int decodePacket(AVPacket* packet, int64_t timestamp, int stripe, bool render,
        int sourceFrame = -1, int* outputFrames = nullptr, std::size_t outputCapacity = 0);
    // Posts the latest composition once; unchanged stripes retain their previous pixels.
    int present();
    int preparePresentation();
    int postPrepared();
    VideoTiming::Report drainTimings() { return timing_.drain(); }
    void dimensions(int* out) const;
    const uint8_t* snapshot(int& width,int& height);
    int decodedWidth_=0, decodedHeight_=0;
    std::atomic<int> surfaceWidth_{0}, surfaceHeight_{0};
private:
    int paint(int stripe);
    int convertCpu(const AVFrame& frame,int top);
    int paintCpu(const AVFrame& frame,int stripe);
    int restoreCpu(bool switchBackend);
    void stagePresentation();
    int width_, height_, stripes_;
    GpuStripeMailbox gpuMailbox_;
    bool cpuStale_=false, gpuDirty_=false, gpuBatchPrepared_=false, gpuBatchFresh_=false;
    VideoTiming timing_;
    GpuRenderer gpu_{&timing_};
    GpuStripeMailbox::Batch gpuBatch_{};
    bool gpuActive_=false;
    std::atomic<bool> gpuDisabled_{true};
    // 0 CPU, 1 GPU pending, 2 GPU active, 3 GPU failure, 4 unsupported YUV,
    // 5 GPU was compiled out, 6 GPU surface/context reset failed.
    std::atomic<int> renderStatus_{0};
    bool dirty_ = false;
    bool prepared_ = false;
    AVCodecContext* codec_ = nullptr;
    AVFrame* frame_ = nullptr;
    SwsContext* scaler_ = nullptr;
    int scalerHeight_=0, scalerFormat_=-1, scalerMatrix_=-1, scalerRange_=-1;
    int requestedThreads_=0, cpuFlags_=0;
    bool sliceCapable_=false;
    ANativeWindow* window_ = nullptr;
    std::vector<uint8_t> pixels_, scratch_, presentation_, standby_;
    bool tripleBuffered_ = false, staged_=false, stagedFresh_=false, stagedDuringPost_=false;
    std::atomic<bool> posting_{false};
    uint64_t generation_=0;
    std::vector<uint64_t> rowVersion_, presentationVersion_, standbyVersion_;
    std::vector<bool> seen_;
    std::vector<bool> changedRows_;
    int dirtyFirst_=0, dirtyLast_=0;
    struct Pending { int64_t timestamp=0; int stripe=0; int sourceFrame=-1; bool used=false; };
    std::array<Pending,128> pending_{};
};
