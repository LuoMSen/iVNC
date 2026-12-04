/* Minimal JNI boundary; Java serializes lifetime, surface changes, and decode calls. */
#include "video-decoder.h"
#include <android/native_window_jni.h>
#include <jni.h>
#include <new>
#include <cstdint>
#include <cerrno>
#include <cstring>
extern "C" {
#include <libavutil/buffer.h>
}
#include <mutex>
#include <memory>
#include <unordered_map>

namespace {
std::mutex registryMutex;
struct Entry { std::mutex mutex, renderMutex; VideoDecoder decoder; AVBufferPool* packetPool=nullptr; int packetCapacity=0; Entry(int w,int h,int n,bool triple,int threads,bool gpu):decoder(w,h,n,triple,threads,gpu){} ~Entry(){av_buffer_pool_uninit(&packetPool);} };
std::unordered_map<jlong,std::shared_ptr<Entry>> registry;
jlong nextHandle=1;
// Keep the entry alive after releasing the registry lock.
std::shared_ptr<Entry> lookup(jlong handle) {
    std::lock_guard<std::mutex> lock(registryMutex);
    auto it=registry.find(handle);
    return it==registry.end()?nullptr:it->second;
}
}

namespace {
jlong createDecoder(jint width, jint height, jint stripes, bool triple, jint threads, bool gpu) {
    try {
        auto decoder=std::make_shared<Entry>(width,height,stripes,triple,threads,gpu);
        if(!decoder->decoder.valid())return 0;
        std::lock_guard<std::mutex> lock(registryMutex);
        if(nextHandle==INT64_MAX)return 0;
        jlong handle=nextHandle++;
        registry.emplace(handle,std::move(decoder));
        return handle;
    } catch (...) { return 0; }
}
}
extern "C" JNIEXPORT jlong JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_create(JNIEnv*,jclass,jint width,jint height,jint stripes) {
    return createDecoder(width,height,stripes,false,0,false);
}
extern "C" JNIEXPORT jlong JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_createConfigured(JNIEnv*,jclass,jint width,jint height,jint stripes,jboolean triple,jint threads,jboolean gpu) {
    return createDecoder(width,height,stripes,triple==JNI_TRUE,threads,gpu==JNI_TRUE);
}
extern "C" JNIEXPORT jintArray JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_decoderInfo(JNIEnv* env,jclass,jlong handle) {
    auto entry=lookup(handle);
    if(!entry)return nullptr;
    const auto info=entry->decoder.decoderInfo();
    constexpr jsize size=6;
    jint values[size];
    for(jsize i=0;i<size;++i)values[i]=info[i];
    auto result=env->NewIntArray(size);
    if(result)env->SetIntArrayRegion(result,0,size,values);
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_renderStatus(JNIEnv*,jclass,jlong handle) {
    auto entry=lookup(handle);
    return entry ? entry->decoder.renderStatus() : 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_bufferCount(JNIEnv*,jclass,jlong handle) {
    auto entry=lookup(handle);
    return entry ? entry->decoder.bufferCount() : 0;
}
extern "C" JNIEXPORT void JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_surface(JNIEnv* env, jclass, jlong handle, jobject surface) {
    auto entry=lookup(handle);
    std::unique_lock<std::mutex> lock;
    if(entry)lock=std::unique_lock<std::mutex>(entry->mutex);
    auto* decoder=entry?&entry->decoder:nullptr;
    if (decoder) { std::lock_guard<std::mutex> render(entry->renderMutex); decoder->setWindow(surface ? ANativeWindow_fromSurface(env, surface) : nullptr); }
}
namespace {
int decodePacket(JNIEnv* env, jlong handle, jbyteArray data, jlong timestamp, jint stripe, bool render,
    jint sourceFrame = -1, jintArray output = nullptr) {
    auto entry=lookup(handle);
    std::unique_lock<std::mutex> lock;
    if(entry)lock=std::unique_lock<std::mutex>(entry->mutex);
    auto* decoder=entry?&entry->decoder:nullptr;
    if (!decoder || !data) return -1;
    int size = env->GetArrayLength(data);
    if (size < 1 || size > 4194304) return -1;
    AVPacket packet{};
    // Pool ref-counted buffers; FFmpeg may retain a reference after send_packet.
    int capacity=4096;while(capacity<size)capacity*=2;
    if(!entry->packetPool||entry->packetCapacity<capacity){
        AVBufferPool* next=av_buffer_pool_init(capacity+AV_INPUT_BUFFER_PADDING_SIZE,nullptr);
        if(!next)return AVERROR(ENOMEM);
        av_buffer_pool_uninit(&entry->packetPool);entry->packetPool=next;entry->packetCapacity=capacity;
    }
    packet.buf=av_buffer_pool_get(entry->packetPool);
    if(!packet.buf)return AVERROR(ENOMEM);
    packet.data=packet.buf->data;packet.size=size;
    memset(packet.data+size,0,AV_INPUT_BUFFER_PADDING_SIZE);
    int result=0;
    env->GetByteArrayRegion(data,0,size,reinterpret_cast<jbyte*>(packet.data));
    if(env->ExceptionCheck()){av_packet_unref(&packet);return -1;}
    constexpr int maxOutputs = 128;
    int labels[maxOutputs];
    if (output && env->GetArrayLength(output) < maxOutputs) { av_packet_unref(&packet); return -1; }
    try {
        if (render) {
            std::lock_guard<std::mutex> renderLock(entry->renderMutex);
            result=decoder->decodePacket(&packet,timestamp,stripe,true);
        } else {
            result=decoder->decodePacket(&packet,timestamp,stripe,false,sourceFrame,
                output ? labels : nullptr, maxOutputs);
        }
    }
    catch (...) { result=AVERROR(ENOMEM); }
    av_packet_unref(&packet);
    if (output && result > 0) {
        jsize count=std::min(maxOutputs,result & 0xffff);
        jint values[maxOutputs];
        for (jsize i=0;i<count;++i) values[i]=labels[i];
        env->SetIntArrayRegion(output,0,count,values);
    }
    return result;
}
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_decode(JNIEnv* env, jclass, jlong handle,
    jbyteArray data, jlong timestamp, jint stripe) {
    return decodePacket(env, handle, data, timestamp, stripe, true);
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_decodeOnly(JNIEnv* env, jclass, jlong handle,
    jbyteArray data, jlong timestamp, jint stripe, jint frame, jintArray output) {
    return decodePacket(env, handle, data, timestamp, stripe, false, frame, output);
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_present(JNIEnv*, jclass, jlong handle) {
    auto entry=lookup(handle);
    std::unique_lock<std::mutex> lock;
    if(entry)lock=std::unique_lock<std::mutex>(entry->mutex);
    auto* decoder=entry?&entry->decoder:nullptr;
    if(!decoder)return -1;
    std::unique_lock<std::mutex> render(entry->renderMutex);
    const int composed=decoder->preparePresentation();
    if(composed<0)return composed;
    lock.unlock();
    int posted = decoder->postPrepared();
    return posted < 0 ? posted : posted | (composed>0 ? 0x20000 : 0);
}
extern "C" JNIEXPORT void JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_destroy(JNIEnv*, jclass, jlong handle) {
    std::shared_ptr<Entry> removed;
    {
        std::lock_guard<std::mutex> lock(registryMutex);
        auto found=registry.find(handle);
        if(found==registry.end())return;
        removed=std::move(found->second);
        registry.erase(found);
    }
    // Native cleanup can touch EGL and the window; keep the handle registry available.
}

extern "C" JNIEXPORT jintArray JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_dimensions(JNIEnv* env,jclass,jlong handle){
    auto entry=lookup(handle);
    std::unique_lock<std::mutex> lock;
    if(entry)lock=std::unique_lock<std::mutex>(entry->mutex);
    auto* decoder=entry?&entry->decoder:nullptr;
    if(!decoder)return nullptr;
    int values[6]={};decoder->dimensions(values);
    jintArray result=env->NewIntArray(6);
    if(result)env->SetIntArrayRegion(result,0,6,values);
    return result;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_snapshot(JNIEnv* env,jclass,jlong handle){
    auto entry=lookup(handle);
    std::unique_lock<std::mutex> lock;
    if(entry)lock=std::unique_lock<std::mutex>(entry->mutex);
    auto* decoder=entry?&entry->decoder:nullptr;int w=0,h=0;
    const uint8_t* pixels=decoder?decoder->snapshot(w,h):nullptr;
    if(!pixels)return nullptr;
    if(w<1||h<1||int64_t(w)*h>8388608)return nullptr;
    jsize size=static_cast<jsize>(int64_t(w)*h*4);auto result=env->NewByteArray(size);
    if(result)env->SetByteArrayRegion(result,0,size,reinterpret_cast<const jbyte*>(pixels));
    return result;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_drainTimings(JNIEnv* env,jclass,jlong handle) {
    auto entry=lookup(handle);
    if (!entry) return nullptr;
    constexpr jsize size = VideoTiming::StageCount * VideoTiming::ValuesPerStage;
    auto result=env->NewLongArray(size);
    if (!result) return nullptr;
    const auto report=entry->decoder.drainTimings();
    jlong values[size];
    for (jsize i=0;i<size;++i) values[i]=report[i];
    env->SetLongArrayRegion(result,0,size,values);
    return result;
}
