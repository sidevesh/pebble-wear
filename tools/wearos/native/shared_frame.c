#include <jni.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>

#define SIDE 260
#define COUNT (SIDE * SIDE)

struct frame {
    uint32_t sequence;
    uint32_t brightness;
    uint32_t rgb;
    int32_t shake;
    uint8_t pixels[COUNT];
};

static int channel_scale(unsigned channel, unsigned max) {
    unsigned level = 100u * (255u - max) / 255u + channel;
    return level < 255u ? (int) level : 255;
}

/* Output native Bitmap RGBA_8888 bytes on both supported little-endian ABIs. */
JNIEXPORT jint JNICALL
Java_org_pebbleos_wear_SharedDisplay_readFrame(JNIEnv *env, jclass cls, jobject mapped,
                                               jobject scratch, jobject output,
                                               jobject edges, jint previous) {
    (void) cls;
    const struct frame *source = (*env)->GetDirectBufferAddress(env, mapped);
    struct frame *frame = (*env)->GetDirectBufferAddress(env, scratch);
    uint32_t *pixels = (*env)->GetDirectBufferAddress(env, output);
    const int32_t *limits = (*env)->GetDirectBufferAddress(env, edges);
    if (!source || !frame || !pixels || !limits) {
        return previous;
    }

    uint32_t sequence = __atomic_load_n(&source->sequence, __ATOMIC_ACQUIRE);
    if ((sequence & 1u) || sequence == (uint32_t) previous) {
        return (jint) sequence;
    }
    memcpy(frame, source, sizeof(*frame));
    __atomic_thread_fence(__ATOMIC_ACQ_REL);
    if (sequence != __atomic_load_n(&source->sequence, __ATOMIC_RELAXED)) {
        return 1; // A producer write raced the copy. Retry on the display thread.
    }

    unsigned brightness = frame->brightness;
    if (brightness == 0 || brightness > 255u) {
        brightness = 255u;
    }
    unsigned red = (frame->rgb >> 16) & 255u;
    unsigned green = (frame->rgb >> 8) & 255u;
    unsigned blue = frame->rgb & 255u;
    unsigned max = red > green ? red : green;
    max = max > blue ? max : blue;
    int rs = channel_scale(red, max);
    int gs = channel_scale(green, max);
    int bs = channel_scale(blue, max);
    uint32_t palette[64];
    for (unsigned i = 0; i < 64; i++) {
        unsigned r = ((i >> 4) & 3u) * 85u * brightness / 255u * rs / 255u;
        unsigned g = ((i >> 2) & 3u) * 85u * brightness / 255u * gs / 255u;
        unsigned b = (i & 3u) * 85u * brightness / 255u * bs / 255u;
        palette[i] = 0xff000000u | (b << 16) | (g << 8) | r;
    }

    int shift = frame->shake;
    if (shift < -1 || shift > 1) {
        shift = 0;
    }
    for (int y = 0; y < SIDE; y++) {
        int left = SIDE / 2 - limits[y];
        int right = SIDE / 2 + limits[y] + 1;
        if (right > SIDE) {
            right = SIDE;
        }
        left += shift;
        right += shift;
        if (left < 0) {
            left = 0;
        }
        if (right > SIDE) {
            right = SIDE;
        }
        const uint8_t *row = &frame->pixels[y * SIDE];
        uint32_t *dest = &pixels[y * SIDE];
        for (int x = 0; x < left; x++) {
            dest[x] = 0xff000000u;
        }
        for (int x = left; x < right; x++) {
            dest[x] = palette[row[x - shift] & 63u];
        }
        for (int x = right; x < SIDE; x++) {
            dest[x] = 0xff000000u;
        }
    }
    return (jint) sequence;
}
