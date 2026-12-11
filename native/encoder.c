#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <errno.h>
#include <stdio.h>
#include <string.h>
#include <limits.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/error.h>
#include <libavutil/opt.h>
#include <libswscale/swscale.h>

typedef struct {
    AVFormatContext *file;
    AVCodecContext *video;
    AVCodecContext *audio;
    AVStream *video_stream;
    AVStream *audio_stream;
    AVFrame *picture;
    AVPacket *packet;
    struct SwsContext *scale;
    uint8_t *rgb;
    int64_t frame_count;
    int64_t sample_count;
} Encoder;

static void clear(Encoder *e) {
    if (!e) return;
    if (e->file) {
        avio_closep(&e->file->pb);
        avformat_free_context(e->file);
    }
    avcodec_free_context(&e->video);
    avcodec_free_context(&e->audio);
    av_frame_free(&e->picture);
    av_packet_free(&e->packet);
    sws_freeContext(e->scale);
    av_free(e->rgb);
    free(e);
}

static void failure(JNIEnv *env, const char *action, int code) {
    char error[AV_ERROR_MAX_STRING_SIZE];
    char message[192];
    av_strerror(code, error, sizeof(error));
    snprintf(message, sizeof(message), "%s: %s", action, error);
    jclass exception = (*env)->FindClass(env, "java/io/IOException");
    if (exception) (*env)->ThrowNew(env, exception, message);
}

static int drain(Encoder *e, AVCodecContext *codec, AVStream *stream, AVFrame *f) {
    int r = avcodec_send_frame(codec, f);
    if (r < 0 && r != AVERROR_EOF) return r;
    for (;;) {
        r = avcodec_receive_packet(codec, e->packet);
        if (r == AVERROR(EAGAIN) || r == AVERROR_EOF) return 0;
        if (r < 0) return r;
        av_packet_rescale_ts(e->packet, codec->time_base, stream->time_base);
        e->packet->stream_index = stream->index;
        r = av_write_frame(e->file, e->packet);
        av_packet_unref(e->packet);
        if (r < 0) return r;
    }
}

JNIEXPORT jlong JNICALL Java_io_github_rolano_videocircles_NativeEncoder_open0(
        JNIEnv *env, jclass type, jbyteArray filename, jint width, jint height, jint fps, jint kbps, jboolean sound) {
    (void) type;
    jsize n = (*env)->GetArrayLength(env, filename);
    if (n <= 0 || n > 32768 || width < 2 || width > 3840 || height < 2 || height > 3840 || ((width | height) & 1) || fps < 10 || fps > 60 || kbps < 200 || kbps > 20000) {
        failure(env, "Invalid recording settings", AVERROR(EINVAL));
        return 0;
    }
    char *path = calloc((size_t)n+1, 1);
    Encoder *e = calloc(1, sizeof(*e));
    int r = AVERROR(ENOMEM);
    if (!path || !e) goto error;
    av_log_set_level(AV_LOG_ERROR);
    (*env)->GetByteArrayRegion(env, filename, 0, n, (jbyte*)path);
    if ((*env)->ExceptionCheck(env)) goto error;
    if ((r=avformat_alloc_output_context2(&e->file, NULL, "mp4", path))<0) goto error;
    const AVCodec *vc = avcodec_find_encoder_by_name("libopenh264");
    if (!vc) {r=AVERROR_ENCODER_NOT_FOUND; goto error;}
    e->video = avcodec_alloc_context3(vc);
    e->video_stream = avformat_new_stream(e->file, NULL);
    e->packet = av_packet_alloc();
    e->picture = av_frame_alloc();
    if (!e->video || !e->video_stream || !e->packet || !e->picture) {r=AVERROR(ENOMEM); goto error;}
    e->video->width=width;
    e->video->height=height;
    e->video->time_base=(AVRational){1,fps};
    e->video->framerate=(AVRational){fps,1};
    e->video->pix_fmt=AV_PIX_FMT_YUV420P;
    e->video->bit_rate=(int64_t)kbps*1000;
    e->video->gop_size=fps*2;
    e->video->max_b_frames=0;
    e->video->thread_count=3;
    e->video->flags|=AV_CODEC_FLAG_GLOBAL_HEADER;
    e->video->color_range=AVCOL_RANGE_MPEG;
    e->video->colorspace=AVCOL_SPC_BT709;
    e->video->color_primaries=AVCOL_PRI_BT709;
    e->video->color_trc=AVCOL_TRC_BT709;
    av_opt_set(e->video->priv_data,"rc_mode","bitrate",0);
    if ((r=avcodec_open2(e->video,vc,NULL))<0) goto error;
    e->video_stream->time_base=e->video->time_base;
    e->video_stream->avg_frame_rate=e->video->framerate;
    if ((r=avcodec_parameters_from_context(e->video_stream->codecpar,e->video))<0) goto error;
    e->picture->format=e->video->pix_fmt;
    e->picture->width=width;
    e->picture->height=height;
    if ((r=av_frame_get_buffer(e->picture,32))<0) goto error;
    e->scale=sws_getContext(width,height,AV_PIX_FMT_RGB24,width,height,AV_PIX_FMT_YUV420P,SWS_FAST_BILINEAR,NULL,NULL,NULL);
    e->rgb=av_mallocz((size_t)width*height*3+AV_INPUT_BUFFER_PADDING_SIZE);
    if (!e->scale || !e->rgb) {r=AVERROR(ENOMEM); goto error;}
    const int *color=sws_getCoefficients(SWS_CS_ITU709);
    sws_setColorspaceDetails(e->scale,color,1,color,0,0,1<<16,1<<16);
    if (sound) {
        const AVCodec *ac=avcodec_find_encoder(AV_CODEC_ID_AAC);
        if (!ac) {r=AVERROR_ENCODER_NOT_FOUND; goto error;}
        e->audio=avcodec_alloc_context3(ac);
        e->audio_stream=avformat_new_stream(e->file,NULL);
        if (!e->audio || !e->audio_stream) {r=AVERROR(ENOMEM); goto error;}
        e->audio->sample_fmt=AV_SAMPLE_FMT_FLTP;
        e->audio->sample_rate=48000;
        e->audio->time_base=(AVRational){1,48000};
        e->audio->ch_layout=(AVChannelLayout)AV_CHANNEL_LAYOUT_STEREO;
        e->audio->bit_rate=96000;
        e->audio->flags|=AV_CODEC_FLAG_GLOBAL_HEADER;
        if ((r=avcodec_open2(e->audio,ac,NULL))<0) goto error;
        e->audio_stream->time_base=e->audio->time_base;
        if ((r=avcodec_parameters_from_context(e->audio_stream->codecpar,e->audio))<0) goto error;
    }
    if ((r=avio_open(&e->file->pb,path,AVIO_FLAG_WRITE))<0) goto error;
    AVDictionary *opts=NULL;
    av_dict_set(&opts,"movflags","+faststart",0);
    r=avformat_write_header(e->file,&opts);
    av_dict_free(&opts);
    if (r<0) goto error;
    free(path);
    return (jlong)(intptr_t)e;
error:
    free(path);
    clear(e);
    if (!(*env)->ExceptionCheck(env)) failure(env,"Open MP4",r);
    return 0;
}

JNIEXPORT void JNICALL Java_io_github_rolano_videocircles_NativeEncoder_video0(
        JNIEnv *env,jclass type,jlong handle,jbyteArray rgb) {
    (void)type;
    Encoder *e=(Encoder*)(intptr_t)handle;
    if (!e || (*env)->GetArrayLength(env,rgb)!=e->video->width*e->video->height*3) {
        failure(env,"Invalid video frame",AVERROR(EINVAL));
        return;
    }
    int r=av_frame_make_writable(e->picture);
    if (r<0) {failure(env,"Prepare video frame",r);return;}
    int stride=e->video->width*3, height=e->video->height;
    (*env)->GetByteArrayRegion(env,rgb,0,stride*height,(jbyte *)e->rgb);
    if ((*env)->ExceptionCheck(env)) return;
    const uint8_t *data[4]={e->rgb+stride*(height-1),NULL,NULL,NULL};
    int steps[4]={-stride,0,0,0};
    r=sws_scale(e->scale,data,steps,0,height,e->picture->data,e->picture->linesize);
    if (r<0) {failure(env,"Convert video frame",r);return;}
    e->picture->pts=e->frame_count++;
    e->picture->duration=1;
    if ((r=drain(e,e->video,e->video_stream,e->picture))<0) failure(env,"Encode video frame",r);
}

JNIEXPORT void JNICALL Java_io_github_rolano_videocircles_NativeEncoder_audio0(
        JNIEnv *env,jclass type,jlong handle,jshortArray pcm,jint samples) {
    (void)type;
    Encoder *e=(Encoder*)(intptr_t)handle;
    if (!e || !e->audio || samples<=0 || samples>e->audio->frame_size || (*env)->GetArrayLength(env,pcm)<samples*2) {
        failure(env,"Invalid audio frame",AVERROR(EINVAL));return;
    }
    AVFrame *f=av_frame_alloc();
    if (!f) {failure(env,"Allocate audio frame",AVERROR(ENOMEM));return;}
    f->format=e->audio->sample_fmt;
    f->sample_rate=e->audio->sample_rate;
    f->nb_samples=samples;
    f->pts=e->sample_count;
    int r=av_channel_layout_copy(&f->ch_layout,&e->audio->ch_layout);
    if (r>=0) r=av_frame_get_buffer(f,0);
    if (r>=0) {
        jshort *a=(*env)->GetShortArrayElements(env,pcm,NULL);
        if (a) {
            float *l=(float *)f->data[0],*rr=(float *)f->data[1];
            for (int i=0;i<samples;i++) {l[i]=a[2*i]/32768.0f;rr[i]=a[2*i+1]/32768.0f;}
            (*env)->ReleaseShortArrayElements(env,pcm,a,JNI_ABORT);
            e->sample_count+=samples;
            r=drain(e,e->audio,e->audio_stream,f);
        }
    }
    av_frame_free(&f);
    if (r<0) failure(env,"Encode audio frame",r);
}

JNIEXPORT jint JNICALL Java_io_github_rolano_videocircles_NativeEncoder_block0(
        JNIEnv *env,jclass type,jlong handle) {
    (void)env;(void)type;
    Encoder *e=(Encoder*)(intptr_t)handle;
    return e && e->audio ? e->audio->frame_size : 0;
}

JNIEXPORT void JNICALL Java_io_github_rolano_videocircles_NativeEncoder_finish0(
        JNIEnv *env,jclass type,jlong handle) {
    (void)type;
    Encoder *e=(Encoder*)(intptr_t)handle;
    if (!e) return;
    int r=drain(e,e->video,e->video_stream,NULL);
    if (r>=0 && e->audio) r=drain(e,e->audio,e->audio_stream,NULL);
    if (r>=0) r=av_write_trailer(e->file);
    if (r<0) failure(env,"Finalize MP4",r);
}

JNIEXPORT void JNICALL Java_io_github_rolano_videocircles_NativeEncoder_close0(
        JNIEnv *env,jclass type,jlong handle) {
    (void)env;(void)type;
    clear((Encoder*)(intptr_t)handle);
}
