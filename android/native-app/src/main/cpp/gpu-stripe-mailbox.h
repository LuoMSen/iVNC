#pragma once
#include <array>
#include <cstddef>
#include <utility>
#include <libavutil/pixfmt.h>
#include <memory>
#include <mutex>
extern "C" {
#include <libavutil/frame.h>
}
class GpuStripeMailbox {
public:
    struct FrameDeleter { void operator()(AVFrame* frame) const { av_frame_free(&frame); } };
    using Frame = std::unique_ptr<AVFrame,FrameDeleter>;
    using Batch = std::array<Frame,64>;
    bool publish(int stripe,const AVFrame* source){
        if(stripe<0||stripe>=64||!source)return false;
        if(source->format!=AV_PIX_FMT_YUV420P||source->width<1||source->height<1||source->width>4096||source->height>4096)return false;
        size_t bytes=0;
        for(int i=0;i<AV_NUM_DATA_POINTERS;i++){
            if(source->buf[i]){
                if(source->buf[i]->size>budget_-bytes)return false;
                bytes+=source->buf[i]->size;
            }
        }
        if(!bytes||source->nb_extended_buf)return false;
        Frame retained(av_frame_clone(source));
        if(!retained)return false;
        std::lock_guard<std::mutex> lock(mutex_);
        if(bytes>budget_-(used_-sizes_[stripe]))return false;
        used_=used_-sizes_[stripe]+bytes;sizes_[stripe]=bytes;
        latest_[stripe]=std::move(retained);
        return true;
    }
    Batch take(){
        Batch batch{};
        std::lock_guard<std::mutex> lock(mutex_);
        batch.swap(latest_);
        sizes_.fill(0);used_=0;
        return batch;
    }
    void clear(){auto discarded=take();}
private:
    std::mutex mutex_;
    Batch latest_{};
    static constexpr size_t budget_=32u*1024u*1024u;
    std::array<size_t,64> sizes_{};
    size_t used_=0;
};
