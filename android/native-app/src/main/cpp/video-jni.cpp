/* Minimal JNI boundary; Java serializes lifetime, surface changes, and decode calls. */
#include "video-decoder.h"
#include <android/native_window_jni.h>
#include <jni.h>
#include <new>

extern "C" JNIEXPORT jlong JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_create(JNIEnv*, jclass, jint width, jint height, jint stripes) {
    auto* decoder = new (std::nothrow) VideoDecoder(width, height, stripes);
    if (!decoder) return 0;
    if (!decoder->valid()) { delete decoder; return 0; }
    return reinterpret_cast<jlong>(decoder);
}
extern "C" JNIEXPORT void JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_surface(JNIEnv* env, jclass, jlong handle, jobject surface) {
    auto* decoder = reinterpret_cast<VideoDecoder*>(handle);
    if (decoder) decoder->setWindow(surface ? ANativeWindow_fromSurface(env, surface) : nullptr);
}
namespace {
int decodePacket(JNIEnv* env, jlong handle, jbyteArray data, jlong timestamp, jint stripe, bool render) {
    auto* decoder = reinterpret_cast<VideoDecoder*>(handle);
    if (!decoder || !data) return -1;
    int size = env->GetArrayLength(data);
    if (size < 1 || size > 4194304) return -1;
    jbyte* bytes = env->GetByteArrayElements(data, nullptr);
    if (!bytes) return -1;
    int result;
    try { result = decoder->decode(reinterpret_cast<uint8_t*>(bytes), size, timestamp, stripe, render); }
    catch (...) { result = AVERROR(ENOMEM); }
    env->ReleaseByteArrayElements(data, bytes, JNI_ABORT);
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
    jbyteArray data, jlong timestamp, jint stripe) {
    return decodePacket(env, handle, data, timestamp, stripe, false);
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_present(JNIEnv*, jclass, jlong handle) {
    auto* decoder = reinterpret_cast<VideoDecoder*>(handle);
    return decoder ? decoder->present() : -1;
}
extern "C" JNIEXPORT void JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_destroy(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<VideoDecoder*>(handle);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_dimensions(JNIEnv* env,jclass,jlong handle){
    auto* decoder=reinterpret_cast<VideoDecoder*>(handle);
    if(!decoder)return nullptr;
    int values[6]={};decoder->dimensions(values);
    jintArray result=env->NewIntArray(6);
    if(result)env->SetIntArrayRegion(result,0,6,values);
    return result;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_ivnc_nativeclient_NativeVideo_snapshot(JNIEnv* env,jclass,jlong handle){
    auto* decoder=reinterpret_cast<VideoDecoder*>(handle);int w=0,h=0;
    const uint8_t* pixels=decoder?decoder->snapshot(w,h):nullptr;
    if(!pixels)return nullptr;
    if(w<1||h<1||int64_t(w)*h>8388608)return nullptr;
    jsize size=static_cast<jsize>(int64_t(w)*h*4);auto result=env->NewByteArray(size);
    if(result)env->SetByteArrayRegion(result,0,size,reinterpret_cast<const jbyte*>(pixels));
    return result;
}
