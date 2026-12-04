/* Low-latency FFmpeg HEVC decoding and bounded RGBA stripe composition for Android. */
#include "video-decoder.h"
#include "gpu-renderer.h" // Compile-check the GPU foundation in the native video target.
#include <algorithm>
#include <cstring>
#include <android/log.h>
extern "C" {
#include <libavutil/cpu.h>
#include <libavutil/imgutils.h>
}

VideoDecoder::VideoDecoder(int width, int height, int stripes, bool tripleBuffer, int threads)
    : width_(width), height_(height), stripes_(stripes), requestedThreads_(std::clamp(threads, 0, 4)) {
    // Limit memory even if a malformed server advertises an unreasonable display.
    if (width < 1 || height < 1 || width > 4096 || height > 4096 ||
        int64_t(width) * height > 8388608 || stripes < 1 || stripes > 64) return;
    const AVCodec* implementation = avcodec_find_decoder(AV_CODEC_ID_HEVC);
    if (!implementation) return;
    codec_ = avcodec_alloc_context3(implementation);
    if (!codec_) return;
    codec_->max_pixels = 8388608;
    // Keep slice threading bounded; frame threading would add pipeline latency.
    // The decoder receives individual coded stripes, so cost depends on pixels
    // per stripe. A set of independent HPSS stripes does not establish that one
    // coded picture contains multiple HEVC slices.
    const int64_t pixelsPerStripe = (int64_t(width) * height + stripes - 1) / stripes;
    int automatic = pixelsPerStripe >= 3000000 ? 2 : 1;
#if defined(MACLINK_DECODER_THREADS) && MACLINK_DECODER_THREADS > 0
    static_assert(MACLINK_DECODER_THREADS <= 4, "decoder thread limit");
    automatic = MACLINK_DECODER_THREADS;
#endif
    sliceCapable_ = (implementation->capabilities & AV_CODEC_CAP_SLICE_THREADS) != 0;
    codec_->thread_count = sliceCapable_ ? (requestedThreads_ ? requestedThreads_ : automatic) : 1;
    codec_->thread_type = sliceCapable_ && codec_->thread_count > 1 ? FF_THREAD_SLICE : 0;
    cpuFlags_ = av_get_cpu_flags();
    codec_->flags |= AV_CODEC_FLAG_LOW_DELAY;
    if (avcodec_open2(codec_, implementation, nullptr) < 0) {
        avcodec_free_context(&codec_);
        return;
    }
    __android_log_print(ANDROID_LOG_INFO,"MacLinkVideo","HEVC threads=%d active_type=%d cpu_flags=0x%x stripes=%d",codec_->thread_count,codec_->active_thread_type,cpuFlags_,stripes_);
    frame_ = av_frame_alloc();
    if (!frame_) { avcodec_free_context(&codec_); return; }
    try {
        pixels_.resize(size_t(width) * height * 4 + AV_INPUT_BUFFER_PADDING_SIZE);
        seen_.resize(stripes, false);
        presentation_.resize(size_t(width)*height*4);
        changedRows_.resize(height,true);
        dirtyLast_=height;
    } catch (...) {
        av_frame_free(&frame_);
        avcodec_free_context(&codec_);
        return;
    }
    if (tripleBuffer) {
        try {
            rowVersion_.resize(height);
            presentationVersion_.resize(height);
            standbyVersion_.resize(height);
            standby_.resize(size_t(width) * height * 4);
            tripleBuffered_=true;
            gpuDisabled_.store(true);
        } catch (...) {
            // The existing two-buffer path remains available.
            std::vector<uint8_t>().swap(standby_);
            std::vector<uint64_t>().swap(rowVersion_);
            std::vector<uint64_t>().swap(presentationVersion_);
            std::vector<uint64_t>().swap(standbyVersion_);
        }
    }
}

VideoDecoder::~VideoDecoder() {
    setWindow(nullptr);
    sws_freeContext(scaler_);
    av_frame_free(&frame_);
    avcodec_free_context(&codec_);
}

void VideoDecoder::setWindow(ANativeWindow* window) {
    gpu_.close();gpuActive_=false;
    gpuMailbox_.clear();gpuBatch_={};gpuReseed_=true;
    ANativeWindow* previous = window_;
    window_ = window; // Incoming reference is owned even when the address is unchanged.
    if (previous) ANativeWindow_release(previous);
    dirty_ = true; // A replacement Surface needs the current composition even without new video.
    surfaceWidth_=0;surfaceHeight_=0;
    if (window_) ANativeWindow_setBuffersGeometry(window_, width_, height_, WINDOW_FORMAT_RGBA_8888);
}

int VideoDecoder::decode(const uint8_t* bytes, int size, int64_t timestamp, int stripe, bool render) {
    if (!codec_ || stripe < 0 || stripe >= stripes_ || size < 1 || size > 4194304) return -1;
    AVPacket storage{};
    AVPacket* packet = &storage;
    int error = av_new_packet(packet, size);
    if (error < 0) { av_packet_unref(packet); return error; }
    memcpy(packet->data, bytes, size); // av_new_packet supplies the required zero padding.
    int result=decodePacket(packet,timestamp,stripe,render);
    av_packet_unref(packet);
    return result;
}

int VideoDecoder::decodePacket(AVPacket* packet,int64_t timestamp,int stripe,bool render,
    int sourceFrame,int* outputFrames,std::size_t outputCapacity) {
    if(!codec_||!packet||stripe<0||stripe>=stripes_||packet->size<1||packet->size>4194304)return -1;
    packet->pts = packet->dts = timestamp;
    int error;
    Pending* slot=nullptr;
    for(auto& item:pending_){if(item.used&&item.timestamp==timestamp){slot=&item;break;}if(!item.used&&!slot)slot=&item;}
    if(!slot)return -4;
    *slot=Pending{timestamp,stripe,sourceFrame,true};
    {
        VideoTiming::Scope timer(timing_, VideoTiming::SendPacket);
        error = avcodec_send_packet(codec_, packet);
    }
    if (error < 0) { slot->used=false; return error; }
    int result = 0;
    for (;;) {
        {
            VideoTiming::Scope timer(timing_, VideoTiming::ReceiveFrame);
            error = avcodec_receive_frame(codec_, frame_);
        }
        if (error < 0) break;
        auto entry=std::find_if(pending_.begin(),pending_.end(),[this](const Pending& item){return item.used&&item.timestamp==frame_->pts;});
        if(entry==pending_.end()){av_frame_unref(frame_);return -3;}
        int painted=paint(entry->stripe);
        entry->used=false;
        av_frame_unref(frame_);
        if (painted < 0) return painted;
        if (outputFrames && std::size_t(result & 0xffff) < outputCapacity)
            outputFrames[result & 0xffff] = entry->sourceFrame;
        result = ((result & 0xffff) + 1) | (result & 0x10000) | painted;
    }
    if (error != AVERROR(EAGAIN) && error != AVERROR_EOF) return error;
    if (tripleBuffered_ && !render && (result & 0xffff) && posting_.load() &&
        !stagedDuringPost_ && dirtyFirst_ < dirtyLast_ &&
        std::all_of(seen_.begin(),seen_.end(),[](bool seen){return seen;})) {
        stagePresentation();
        stagedDuringPost_=true;
    }
    if (render) { int posted=present(); if(posted<0)return posted; result|=posted; }
    return result;
}

int VideoDecoder::paint(int stripe) {
    if (frame_->width != width_ || frame_->height < 1 || frame_->height > height_ + 64 || stripe<0 || stripe>=stripes_) return -5;
    const int y = stripe * frame_->height;
    if(y>=height_)return -5;
    // Convert into a full-height scratch stripe so the last padded stripe cannot overflow.
    const bool padded = frame_->height > height_ - y;
    {
        VideoTiming::Scope timer(timing_, VideoTiming::ConvertRgba);
        const auto format=AVPixelFormat(frame_->format);
        if (!scaler_ || scalerHeight_ != frame_->height || scalerFormat_ != format) {
            scaler_ = sws_getCachedContext(scaler_, width_, frame_->height, format,
                width_, frame_->height, AV_PIX_FMT_RGBA, SWS_BILINEAR, nullptr, nullptr, nullptr);
            if (!scaler_) return -6;
            scalerHeight_ = frame_->height;
            scalerFormat_ = format;
            scalerMatrix_ = scalerRange_ = -1;
        }
        int matrix=SWS_CS_DEFAULT;
        switch (frame_->colorspace) {
            case AVCOL_SPC_BT709: matrix=SWS_CS_ITU709; break;
            case AVCOL_SPC_FCC: matrix=SWS_CS_FCC; break;
            case AVCOL_SPC_SMPTE240M: matrix=SWS_CS_SMPTE240M; break;
            case AVCOL_SPC_BT2020_NCL: matrix=SWS_CS_BT2020; break;
            default: break;
        }
        const int range=frame_->color_range == AVCOL_RANGE_JPEG || format == AV_PIX_FMT_YUVJ420P ||
            format == AV_PIX_FMT_YUVJ422P || format == AV_PIX_FMT_YUVJ444P || format == AV_PIX_FMT_YUVJ440P;
        if (scalerMatrix_ != matrix || scalerRange_ != range) {
            const int* coefficients = sws_getCoefficients(matrix);
            if (sws_setColorspaceDetails(scaler_, coefficients, range, coefficients, 1, 0, 1 << 16, 1 << 16) >= 0) {
                scalerMatrix_ = matrix;
                scalerRange_ = range;
            }
        }
        if (padded) {
            try { const size_t required=size_t(width_) * frame_->height * 4 + AV_INPUT_BUFFER_PADDING_SIZE; if(scratch_.size()<required)scratch_.resize(required); }
            catch (...) { return AVERROR(ENOMEM); }
        }
        uint8_t* destinations[] = { padded ? scratch_.data() : pixels_.data() + size_t(y) * width_ * 4, nullptr, nullptr, nullptr };
        int strides[] = { width_ * 4, 0, 0, 0 };
        if (sws_scale(scaler_, frame_->data, frame_->linesize, 0, frame_->height, destinations, strides) != frame_->height) return -7;
    }
    {
        VideoTiming::Scope timer(timing_, VideoTiming::ComposeCpu);
        if (padded) memcpy(pixels_.data() + size_t(y) * width_ * 4, scratch_.data(),
            size_t(height_ - y) * width_ * 4);
        decodedWidth_=frame_->width; decodedHeight_=frame_->height;
        const int bottom=std::min(height_,y+frame_->height);
        if (tripleBuffered_) std::fill(rowVersion_.begin()+y,rowVersion_.begin()+bottom,++generation_);
        else std::fill(changedRows_.begin()+y,changedRows_.begin()+bottom,true);
        dirtyFirst_=std::min(dirtyFirst_,y);
        dirtyLast_=std::max(dirtyLast_,std::min(height_,y+frame_->height));
        seen_[stripe] = true;
    }
    if(gpuDisabled_.load()&&gpuCapture_){gpuCapture_=false;gpuMailbox_.clear();}
    if(gpuCapture_&&!gpuMailbox_.publish(stripe,frame_)){
        gpuCaptureFailed_.store(true);
        gpuCapture_=false;
        gpuMailbox_.clear();
    }
    dirty_ = true;
    return 0;
}

void VideoDecoder::stagePresentation() {
    if (dirtyFirst_ < dirtyLast_) {
        VideoTiming::Scope timer(timing_, VideoTiming::CopyDesktop);
        // Standby and posting buffers may have different row versions after a swap.
        for (int row=0;row<height_;) {
            if (standbyVersion_[row]==rowVersion_[row]) { ++row; continue; }
            const int first=row;
            while (row<height_ && standbyVersion_[row]!=rowVersion_[row]) {
                standbyVersion_[row]=rowVersion_[row];
                ++row;
            }
            const size_t offset=size_t(first)*width_*4;
            memcpy(standby_.data()+offset,pixels_.data()+offset,size_t(row-first)*width_*4);
        }
        stagedFresh_=true;
    } else if (!staged_) {
        // A replacement Surface can repost the current front buffer.
        prepared_=true;
        dirty_=false;
        return;
    }
    staged_=true;
    dirtyFirst_=height_;dirtyLast_=0;dirty_=false;
}

int VideoDecoder::preparePresentation() {
    if (!dirty_ && !staged_) return 0;
    // All regions are required only for initialization. Apple subsequently sends
    // dirty stripes independently; unchanged regions may never arrive again.
    if (!std::all_of(seen_.begin(), seen_.end(), [](bool seen) { return seen; })) return 0;
    if (tripleBuffered_) {
        if (dirty_) stagePresentation();
        stagedDuringPost_=false;
        if (!staged_) return 0;
        presentation_.swap(standby_);
        presentationVersion_.swap(standbyVersion_);
        prepared_=true;staged_=false;
        const bool fresh=stagedFresh_;
        stagedFresh_=false;
        return fresh ? 1 : 0;
    }
    const bool fresh = dirtyFirst_ < dirtyLast_;
    if (fresh) {
        VideoTiming::Scope timer(timing_, VideoTiming::CopyDesktop);
        for(int row=dirtyFirst_;row<dirtyLast_;){
            if(!changedRows_[row]){++row;continue;}
            int first=row;while(row<dirtyLast_&&changedRows_[row])++row;
            size_t offset=size_t(first)*width_*4;
            memcpy(presentation_.data()+offset,pixels_.data()+offset,size_t(row-first)*width_*4);
            std::fill(changedRows_.begin()+first,changedRows_.begin()+row,false);
        }
    }
#ifdef MACLINK_EXPERIMENTAL_GPU
    // Keep the GPU batch aligned with the prepared CPU mosaic. If a prior post
    // failed, reseed rather than losing its pending dirty stripes.
    if(prepared_)gpuReseed_=true;
    if(gpuDisabled_.load()){gpuMailbox_.clear();gpuBatch_={};}
    else gpuBatch_=gpuMailbox_.take();
#endif
    dirtyFirst_=height_;dirtyLast_=0;
    prepared_=true;
    dirty_=false;
#ifdef MACLINK_EXPERIMENTAL_GPU
    if(!gpuDisabled_.load()&&!gpuCaptureFailed_.load())gpuCapture_=true;
#endif
    return fresh ? 1 : 0;
}

int VideoDecoder::present() {
    preparePresentation();
    return postPrepared();
}

int VideoDecoder::postPrepared() {
    if(!prepared_)return 0;
    if (!window_) return 0; // Keep the completed picture until the TextureView surface is ready.
    struct PostScope {
        std::atomic<bool>& posting;
        explicit PostScope(std::atomic<bool>& value) : posting(value) { posting.store(true); }
        ~PostScope() { posting.store(false); }
    } postScope(posting_);
    // Experimental GPU presentation: CPU mosaic remains authoritative for fallback.
    // Opt in at build time until device validation is complete.
#ifdef MACLINK_EXPERIMENTAL_GPU
    if(!gpuDisabled_){
        bool ok=gpuActive_?gpu_.attach():gpu_.open(window_);
        if(ok){
            // The batch was frozen with the CPU presentation under the decoder lock.
            if(!gpuActive_||gpuReseed_||gpuCaptureFailed_.load())ok=gpu_.seedDesktop(presentation_.data(),width_,height_);
            else ok=gpu_.consume(gpuBatch_,stripes_);
            if(ok)ok=gpu_.presentDesktop();
        }
        if(ok)ok=gpu_.detach();
        if(ok){gpuBatch_={};gpuActive_=true;gpuReseed_=false;prepared_=false;surfaceWidth_=width_;surfaceHeight_=height_;return 0x10000;}
        gpu_.close();gpuActive_=false;gpuDisabled_=true;
        gpuMailbox_.clear();gpuBatch_={};
        surfaceWidth_=0;surfaceHeight_=0;
    }
#endif
    // TextureView may resize or replace its surface while the user zooms or switches apps.
    // Reassert stream buffer dimensions and skip transient presentation failures; decoding
    // continues so the next foreground surface can display a current picture immediately.
    if (surfaceWidth_ != width_ || surfaceHeight_ != height_) {
        if (ANativeWindow_setBuffersGeometry(window_, width_, height_, WINDOW_FORMAT_RGBA_8888) != 0) return 0;
    }
    ANativeWindow_Buffer buffer;
    int lockResult;
    {
        VideoTiming::Scope timer(timing_, VideoTiming::WindowLock);
        lockResult = ANativeWindow_lock(window_, &buffer, nullptr);
    }
    if (lockResult != 0) { surfaceWidth_=0;surfaceHeight_=0; return 0; }
    auto unlockAndPost = [this] {
        VideoTiming::Scope timer(timing_, VideoTiming::WindowPost);
        return ANativeWindow_unlockAndPost(window_);
    };
    surfaceWidth_=buffer.width; surfaceHeight_=buffer.height;
    if (!buffer.bits || buffer.format != WINDOW_FORMAT_RGBA_8888 || buffer.stride < width_ || buffer.width != width_ || buffer.height != height_) {
        unlockAndPost();
        surfaceWidth_=0;surfaceHeight_=0;
        return 0;
    }
    {
        VideoTiming::Scope timer(timing_, VideoTiming::CopyWindow);
        if (buffer.stride == width_) {
            memcpy(buffer.bits, presentation_.data(), size_t(width_) * height_ * 4);
        } else {
            for (int row = 0; row < height_; row++)
                memcpy(static_cast<uint8_t*>(buffer.bits) + size_t(row) * buffer.stride * 4,
                    presentation_.data() + size_t(row) * width_ * 4, size_t(width_) * 4);
        }
    }
    if (unlockAndPost() != 0) { surfaceWidth_=0;surfaceHeight_=0; return 0; }
    prepared_ = false;
    return 0x10000;
}

std::array<int, 6> VideoDecoder::decoderInfo() const {
    int neon=0;
#if defined(AV_CPU_FLAG_NEON) && (defined(__aarch64__) || defined(__arm__))
    neon=(cpuFlags_ & AV_CPU_FLAG_NEON) != 0;
#endif
    return {requestedThreads_,codec_->thread_count,codec_->active_thread_type,sliceCapable_,cpuFlags_,neon};
}

void VideoDecoder::dimensions(int* out) const {
    out[0]=decodedWidth_;out[1]=decodedHeight_;out[2]=0;out[3]=0;
    if (!seen_.empty() && std::all_of(seen_.begin(),seen_.end(),[](bool seen){return seen;})){out[2]=width_;out[3]=height_;}
    out[4]=surfaceWidth_.load();out[5]=surfaceHeight_.load();
}

const uint8_t* VideoDecoder::snapshot(int& width,int& height) const {
    if(seen_.empty()||!std::all_of(seen_.begin(),seen_.end(),[](bool seen){return seen;}))return nullptr;
    width=width_;height=height_;return pixels_.data();
}
