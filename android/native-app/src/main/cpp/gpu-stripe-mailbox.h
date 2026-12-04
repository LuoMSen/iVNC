#pragma once
#include <array>
#include <cstddef>
#include <memory>
#include <utility>
extern "C" {
#include <libavutil/frame.h>
#include <libavutil/pixfmt.h>
}

// The decoder mutex protects publication and snapshots. A detached batch owns
// its own references while drawing, regardless of subsequent decoder updates.
class GpuStripeMailbox {
public:
    using Frame = std::shared_ptr<AVFrame>;
    using Batch = std::array<Frame,64>;

    bool publish(int stripe,const AVFrame* source) {
        if (stripe<0 || stripe>=64 || !source || source->nb_extended_buf) return false;
        size_t bytes=0;
        for (int i=0;i<AV_NUM_DATA_POINTERS;i++) {
            if (!source->buf[i]) continue;
            if (source->buf[i]->size>budget_-bytes) return false;
            bytes+=source->buf[i]->size;
        }
        if (!bytes || bytes>budget_-(used_-sizes_[stripe])) return false;
        auto* clone=av_frame_clone(source);
        if (!clone) return false;
        try {
            latest_[stripe]=Frame(clone,[](AVFrame* frame){av_frame_free(&frame);});
        } catch (...) {
            return false; // shared_ptr invokes its deleter on allocation failure.
        }
        used_=used_-sizes_[stripe]+bytes;
        sizes_[stripe]=bytes;
        dirty_[stripe]=true;
        return true;
    }

    const Batch& latest() const { return latest_; }

    Batch take(bool full) {
        if (full) { dirty_.fill(false); return latest_; }
        Batch batch{};
        for (size_t i=0;i<batch.size();++i) {
            if (dirty_[i]) batch[i]=latest_[i];
        }
        dirty_.fill(false);
        return batch;
    }

    void clear() {
        latest_={};
        dirty_.fill(false);
        sizes_.fill(0);
        used_=0;
    }

private:
    Batch latest_{};
    static constexpr size_t budget_=32u*1024u*1024u;
    std::array<size_t,64> sizes_{};
    std::array<bool,64> dirty_{};
    size_t used_=0;
};
