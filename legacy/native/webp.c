#include <jni.h>
#include "src/webp/decode.h"

// A read-only file mapping keeps the compressed image off Dalvik's heap.
JNIEXPORT jintArray JNICALL Java_mk_ry_redollars_legacy_WebImage_pixels(
    JNIEnv *env, jclass cls, jobject data, jint limit, jint cx, jint cy) {
    const uint8_t *bytes = (*env)->GetDirectBufferAddress(env, data);
    jlong n = (*env)->GetDirectBufferCapacity(env, data);
    WebPDecoderConfig c;
    if (!bytes || n < 12 || n > 4194304 || !WebPInitDecoderConfig(&c) ||
        WebPGetFeatures(bytes,n,&c.input) != VP8_STATUS_OK || c.input.has_animation)
        return NULL;
    int w=c.input.width, h=c.input.height;
    if ((long long)w*h>40000000 || limit<0 || limit>768) return NULL;
    if (limit && cx>=0) {
        int tw=w<limit?w:limit, th=h<limit?h:limit;
        int x=cx-tw/2, y=cy-th/2;
        c.options.use_cropping=1;
        c.options.crop_left=x<0?0:x>w-tw?w-tw:x;
        c.options.crop_top=y<0?0:y>h-th?h-th:y;
        c.options.crop_width=w=tw;
        c.options.crop_height=h=th;
    } else if (limit && (w>limit || h>limit)) {
        int edge=w>h?w:h;
        c.options.use_scaling=1;
        c.options.scaled_width=w=(w*limit+edge-1)/edge;
        c.options.scaled_height=h=(h*limit+edge-1)/edge;
    }
    jint size[2]={w,h};
    jintArray result=(*env)->NewIntArray(env,2+(limit?w*h:0));
    if (!result) return NULL;
    (*env)->SetIntArrayRegion(env,result,0,2,size);
    if (!limit) return result;
    c.output.colorspace=MODE_BGRA;
    if (WebPDecode(bytes,n,&c)!=VP8_STATUS_OK) {
        WebPFreeDecBuffer(&c.output);
        return NULL;
    }
    (*env)->SetIntArrayRegion(env,result,2,w*h,(jint *)c.output.u.RGBA.rgba);
    WebPFreeDecBuffer(&c.output);
    return result;
}
