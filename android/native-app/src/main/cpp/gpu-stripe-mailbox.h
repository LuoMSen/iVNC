#pragma once
#include <array>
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
        Frame retained(av_frame_clone(source));
        if(!retained)return false;
        std::lock_guard<std::mutex> lock(mutex_);
        latest_[stripe]=std::move(retained);
        return true;
    }
    Batch take(){
        Batch batch{};
        std::lock_guard<std::mutex> lock(mutex_);
        batch.swap(latest_);
        return batch;
    }
    void clear(){auto discarded=take();}
private:
    std::mutex mutex_;
    Batch latest_{};
};
