#include <jni.h>
#include <stdint.h>
#include <string.h>
#include <errno.h>
#include <stdio.h>
#include <limits.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/mem.h>
#include <libswscale/swscale.h>
#include <libswresample/swresample.h>

#define RATE 48000
#define LIMIT 3840
#define NATIVE(name) Java_io_github_rolano_videocircles_NativePlayback_ ## name

typedef struct {
    AVFormatContext *input;
    AVCodecContext *codec;
    AVPacket *packet;
    AVFrame *frame;
    AVStream *stream;
    int64_t seek, fallback, origin;
    int index, draining;
} Reader;

typedef struct {
    Reader video, audio;
    struct SwsContext *scale;
    struct SwrContext *resample;
    uint8_t *pcm, *rgba;
    unsigned pcm_bytes, rgba_bytes;
    int pending, cursor, rate, format;
    AVChannelLayout channels;
    int width, height;
} Player;

static void error(JNIEnv *env,const char *message,int status) {
    char detail[AV_ERROR_MAX_STRING_SIZE], buffer[256];
    if ((*env)->ExceptionCheck(env)) return;
    av_strerror(status,detail,sizeof detail);
    snprintf(buffer,sizeof buffer,"%s: %s",message,detail);
    jclass cls=(*env)->FindClass(env,"java/io/IOException");
    if (cls) (*env)->ThrowNew(env,cls,buffer);
}

static void reader_close(Reader *r) {
    av_frame_free(&r->frame);
    av_packet_free(&r->packet);
    avcodec_free_context(&r->codec);
    avformat_close_input(&r->input);
}

static void player_close(Player *p) {
    if (!p) return;
    reader_close(&p->video);
    reader_close(&p->audio);
    sws_freeContext(p->scale);
    swr_free(&p->resample);
    av_channel_layout_uninit(&p->channels);
    av_free(p->pcm);
    av_free(p->rgba);
    av_free(p);
}

static int reader_open(Reader *r,const char *path,enum AVMediaType type,enum AVCodecID id) {
    AVDictionary *options=NULL;
    av_dict_set(&options,"protocol_whitelist","file",0);
    av_dict_set(&options,"enable_drefs","0",0);
    av_dict_set(&options,"max_streams","16",0);
    int status=avformat_open_input(&r->input,path,av_find_input_format("mov"),&options);
    av_dict_free(&options);
    if (status<0) return status;
    r->index=av_find_best_stream(r->input,type,-1,-1,NULL,0);
    if (r->index<0) return r->index;
    r->stream=r->input->streams[r->index];
    if (r->stream->codecpar->codec_id!=id) return AVERROR_DECODER_NOT_FOUND;
    if (type==AVMEDIA_TYPE_VIDEO &&
        (r->stream->codecpar->width<2 || r->stream->codecpar->height<2 ||
         r->stream->codecpar->width>LIMIT || r->stream->codecpar->height>LIMIT))
        return AVERROR(EINVAL);
    const AVCodec *codec=avcodec_find_decoder(id);
    if (!codec) return AVERROR_DECODER_NOT_FOUND;
    r->codec=avcodec_alloc_context3(codec);
    r->packet=av_packet_alloc();
    r->frame=av_frame_alloc();
    if (!r->codec || !r->packet || !r->frame) return AVERROR(ENOMEM);
    status=avcodec_parameters_to_context(r->codec,r->stream->codecpar);
    if (status<0) return status;
    r->codec->max_pixels=16777216;
    r->codec->thread_count=2;
    r->codec->pkt_timebase=r->stream->time_base;
    r->origin=r->input->start_time==AV_NOPTS_VALUE?0:r->input->start_time;
    return avcodec_open2(r->codec,codec,NULL);
}

static int reader_next(Reader *r) {
    av_frame_unref(r->frame);
    for (;;) {
        int status=avcodec_receive_frame(r->codec,r->frame);
        if (status!=AVERROR(EAGAIN)) return status;
        if (r->draining) return AVERROR_EOF;
        do {
            status=av_read_frame(r->input,r->packet);
            if (status<0 || r->packet->stream_index==r->index) break;
            av_packet_unref(r->packet);
        } while (1);
        if (status==AVERROR_EOF) {
            r->draining=1;
            status=avcodec_send_packet(r->codec,NULL);
        } else if (status>=0) {
            status=avcodec_send_packet(r->codec,r->packet);
            av_packet_unref(r->packet);
        }
        if (status<0) return status;
    }
}

static int64_t frame_time(Reader *r,int64_t increment) {
    int64_t pts=r->frame->best_effort_timestamp;
    int64_t timestamp=pts==AV_NOPTS_VALUE?r->fallback:
            av_rescale_q(pts,r->stream->time_base,AV_TIME_BASE_Q)-r->origin;
    r->fallback=timestamp+increment;
    return timestamp;
}

static int reader_seek(Reader *r,int64_t target,int64_t preroll) {
    int64_t start=target>preroll?target-preroll:0;
    int64_t timestamp=av_rescale_q(start+r->origin,AV_TIME_BASE_Q,r->stream->time_base);
    int status=av_seek_frame(r->input,r->index,timestamp,AVSEEK_FLAG_BACKWARD);
    if (status<0) return status;
    avcodec_flush_buffers(r->codec);
    av_packet_unref(r->packet);
    av_frame_unref(r->frame);
    r->draining=0;
    r->fallback=start;
    r->seek=target;
    return 0;
}

JNIEXPORT jlong JNICALL NATIVE(open0)(JNIEnv *env,jclass cls,jbyteArray filename,jlongArray metadata) {
    (void)cls;
    jsize n=(*env)->GetArrayLength(env,filename);
    char *path=av_malloc((size_t)n+1);
    Player *p=av_mallocz(sizeof *p);
    int status=AVERROR(ENOMEM);
    if (!path || !p) goto fail;
    (*env)->GetByteArrayRegion(env,filename,0,n,(jbyte *)path);
    if ((*env)->ExceptionCheck(env)) goto fail;
    path[n]=0;
    status=reader_open(&p->video,path,AVMEDIA_TYPE_VIDEO,AV_CODEC_ID_H264);
    if (status<0) goto fail;
    p->width=p->video.codec->width;
    p->height=p->video.codec->height;
    if (p->width<2 || p->height<2 || p->width>LIMIT || p->height>LIMIT) {
        status=AVERROR(EINVAL);
        goto fail;
    }
    status=reader_open(&p->audio,path,AVMEDIA_TYPE_AUDIO,AV_CODEC_ID_AAC);
    int audio_ok=status>=0;
    if (status==AVERROR_STREAM_NOT_FOUND) reader_close(&p->audio);
    else if (!audio_ok) goto fail;
    int64_t duration=p->video.input->duration;
    if (duration<=0) duration=av_rescale_q(p->video.stream->duration,p->video.stream->time_base,AV_TIME_BASE_Q);
    if (duration<0 || duration>INT64_C(864000000000)) {
        status=AVERROR(EINVAL);
        goto fail;
    }
    jlong values[4]={p->width,p->height,duration,audio_ok?RATE:0};
    (*env)->SetLongArrayRegion(env,metadata,0,4,values);
    if ((*env)->ExceptionCheck(env)) goto fail;
    av_free(path);
    return (jlong)(intptr_t)p;

fail:
    av_free(path);
    player_close(p);
    error(env,"Could not open video",status);
    return 0;
}

JNIEXPORT void JNICALL NATIVE(seek0)(JNIEnv *env,jclass cls,jlong handle,jlong timestamp) {
    (void)cls;
    Player *p=(Player *)(intptr_t)handle;
    int status=reader_seek(&p->video,timestamp,0);
    if (status>=0 && p->audio.codec) status=reader_seek(&p->audio,timestamp,250000);
    swr_free(&p->resample);
    p->pending=p->cursor=0;
    if (status<0) error(env,"Could not seek video",status);
}

JNIEXPORT jlong JNICALL NATIVE(video0)(JNIEnv *env,jclass cls,jlong handle,jobject target) {
    (void)cls;
    Player *p=(Player *)(intptr_t)handle;
    Reader *r=&p->video;
    AVFrame *f=r->frame;
    int status;
    for (;;) {
        status=reader_next(r);
        if (status<0) break;
        AVRational fps=r->stream->avg_frame_rate;
        int64_t delta=fps.num>0 && fps.den>0?av_rescale_q(1,av_inv_q(fps),AV_TIME_BASE_Q):33333;
        int64_t timestamp=frame_time(r,delta);
        if (timestamp<r->seek) continue;
        if (f->width<2 || f->height<2 || f->width>LIMIT || f->height>LIMIT) {
            status=AVERROR(EINVAL);
            break;
        }
        uint8_t *data=(*env)->GetDirectBufferAddress(env,target);
        if (!data || (*env)->GetDirectBufferCapacity(env,target)<(jlong)p->width*p->height*4) {
            status=AVERROR(EINVAL);
            break;
        }
        p->scale=sws_getCachedContext(p->scale,f->width,f->height,f->format,p->width,p->height,
                AV_PIX_FMT_RGBA,SWS_BILINEAR,NULL,NULL,NULL);
        if (!p->scale) {
            status=AVERROR(ENOMEM);
            break;
        }
        int row=p->width*4, pitch=(row+31)&~31;
        av_fast_malloc(&p->rgba,&p->rgba_bytes,(size_t)pitch*p->height+64);
        if (!p->rgba) {
            status=AVERROR(ENOMEM);
            break;
        }
        uint8_t *destination[4]={p->rgba,NULL,NULL,NULL};
        int stride[4]={pitch,0,0,0};
        status=sws_scale(p->scale,(const uint8_t * const *)f->data,f->linesize,0,f->height,destination,stride);
        if (status!=p->height) {
            status=status<0?status:AVERROR(EINVAL);
            break;
        }
        for(int y=0;y<p->height;y++)
            memcpy(data+(size_t)y*row,p->rgba+(size_t)y*pitch,(size_t)row);
        return timestamp;
    }
    if (status!=AVERROR_EOF) error(env,"Could not decode video frame",status);
    return -1;
}

static int resample(Player *p,AVFrame *f) {
    if (!p->resample || p->rate!=f->sample_rate || p->format!=f->format ||
            av_channel_layout_compare(&p->channels,&f->ch_layout)) {
        AVChannelLayout stereo=AV_CHANNEL_LAYOUT_STEREO;
        swr_free(&p->resample);
        av_channel_layout_uninit(&p->channels);
        int status=av_channel_layout_copy(&p->channels,&f->ch_layout);
        if (status<0) return status;
        p->rate=f->sample_rate;
        p->format=f->format;
        status=swr_alloc_set_opts2(&p->resample,&stereo,AV_SAMPLE_FMT_S16,RATE,
                &p->channels,f->format,f->sample_rate,0,NULL);
        if (status<0) return status;
        status=swr_init(p->resample);
        if (status<0) return status;
    }
    int samples=swr_get_out_samples(p->resample,f->nb_samples);
    if (samples<0 || samples>RATE*2) return AVERROR(EINVAL);
    av_fast_malloc(&p->pcm,&p->pcm_bytes,(size_t)samples*4);
    if (!p->pcm) return AVERROR(ENOMEM);
    return swr_convert(p->resample,&p->pcm,samples,(const uint8_t **)f->extended_data,f->nb_samples);
}

JNIEXPORT jint JNICALL NATIVE(audio0)(JNIEnv *env,jclass cls,jlong handle,jobject target) {
    (void)cls;
    Player *p=(Player *)(intptr_t)handle;
    Reader *r=&p->audio;
    if (!r->codec) return 0;
    uint8_t *dest=(*env)->GetDirectBufferAddress(env,target);
    jlong capacity=(*env)->GetDirectBufferCapacity(env,target)/4;
    if (!dest || capacity<1 || capacity>INT_MAX) {
        error(env,"Invalid audio buffer",AVERROR(EINVAL));
        return 0;
    }
    while (p->cursor>=p->pending) {
        int status=reader_next(r);
        if (status==AVERROR_EOF) return 0;
        if (status<0) {
            error(env,"Could not decode audio",status);
            return 0;
        }
        AVFrame *f=r->frame;
        if (f->sample_rate<=0 || f->nb_samples<=0 || f->ch_layout.nb_channels<=0) {
            error(env,"Invalid audio frame",AVERROR(EINVAL));
            return 0;
        }
        int64_t timestamp=frame_time(r,av_rescale(f->nb_samples,AV_TIME_BASE,f->sample_rate));
        status=resample(p,f);
        if (status<0) {
            error(env,"Could not convert audio",status);
            return 0;
        }
        p->pending=status;
        int64_t drop=timestamp<r->seek?av_rescale_rnd(r->seek-timestamp,RATE,AV_TIME_BASE,AV_ROUND_UP):0;
        p->cursor=(int)(drop<p->pending?drop:p->pending);
    }
    int count=p->pending-p->cursor;
    if (count>capacity) count=(int)capacity;
    memcpy(dest,p->pcm+p->cursor*4,(size_t)count*4);
    p->cursor+=count;
    return count;
}

JNIEXPORT void JNICALL NATIVE(close0)(JNIEnv *env,jclass cls,jlong handle) {
    (void)env;
    (void)cls;
    player_close((Player *)(intptr_t)handle);
}
