package dev.mudkip.cake.clip;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.Util;
import org.bytedeco.ffmpeg.avcodec.AVCodecParameters;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVIOContext;
import org.bytedeco.ffmpeg.avutil.AVDictionary;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avformat;
import org.bytedeco.ffmpeg.global.avutil;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class ClipMuxer {
    private ClipMuxer() {
    }

    static Path save(ReplayHistory.Snapshot clip) throws IOException {
        var directory = FabricLoader.getInstance().getGameDir().resolve("clips");
        Files.createDirectories(directory);
        var temporary = Files.createTempFile(directory, ".cake-", ".part");
        var matroska = clip.video().codec_id() == avcodec.AV_CODEC_ID_VP9;
        var extension = matroska ? ".mkv" : ".mp4";

        try {
            ClipMuxer.write(clip, temporary, matroska ? "matroska" : "mp4");
            var name = Util.getFilenameFormattedDateTime();
            var file = directory.resolve(name + extension);
            var suffix = 1;

            while (Files.exists(file)) {
                file = directory.resolve(name + "_" + suffix++ + extension);
            }

            return Files.move(temporary, file);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void write(ReplayHistory.Snapshot clip, Path path, String format) {
        var output = new AVFormatContext(null);
        var file = new AVIOContext(null);
        ClipEncoder.check(avformat.avformat_alloc_output_context2(output, null, format, path.toString()));

        try {
            if (format.equals("mp4")) {
                ClipEncoder.check(avutil.av_opt_set(output, "avoid_negative_ts", "0", 0));
                ClipEncoder.check(avutil.av_opt_set(output.priv_data(), "use_editlist", "1", 0));
            }

            ClipMuxer.stream(output, clip.video());

            if (clip.audio() != null) {
                ClipMuxer.stream(output, clip.audio());
            }

            ClipEncoder.check(avformat.avio_open(file, path.toString(), avformat.AVIO_FLAG_WRITE));
            output.pb(file);
            ClipEncoder.check(avformat.avformat_write_header(output, (AVDictionary) null));
            clip.sort();
            ClipMuxer.packets(output, clip);
            ClipEncoder.check(avformat.av_write_trailer(output));
            ClipEncoder.check(file.error());
        } finally {
            avformat.avformat_free_context(output);

            if (!file.isNull()) {
                ClipEncoder.check(avformat.avio_close(file));
            }
        }
    }

    private static void stream(AVFormatContext output, AVCodecParameters parameters) {
        var stream = avformat.avformat_new_stream(output, null);
        ClipEncoder.check(avcodec.avcodec_parameters_copy(stream.codecpar(), parameters));
        stream.time_base().num(1).den(parameters.codec_type() == avutil.AVMEDIA_TYPE_VIDEO ? 90000 : 48000);

        if (parameters.codec_id() == avcodec.AV_CODEC_ID_HEVC) {
            stream.codecpar().codec_tag(0x31637668);
        }
    }

    private static void packets(AVFormatContext output, ReplayHistory.Snapshot clip) {
        var packet = avcodec.av_packet_alloc();
        var samples = clip.samples();
        var frames = 0;
        var longest = 0L;
        var longestAt = 0L;

        try {
            for (var index = 0; index < samples.size(); index++) {
                var sample = samples.get(index);
                var stream = output.streams(sample.audio ? 1 : 0);
                ClipEncoder.check(avcodec.av_packet_ref(packet, sample.packet));
                packet.stream_index(stream.index()).pos(-1L).pts(sample.pts - clip.start()).dts(sample.dts - clip.start());
                var duration = clip.end() - sample.pts;

                if (sample.audio) {
                    duration = Math.min(duration, packet.duration());
                } else {
                    for (var next = index + 1; next < samples.size(); next++) {
                        var following = samples.get(next);

                        if (!following.audio) {
                            duration = following.dts - sample.dts;
                            break;
                        }
                    }

                    var visible = duration - Math.max(0L, clip.start() - sample.pts);

                    if (visible > 0L) {
                        frames++;

                        if (visible > longest) {
                            longest = visible;
                            longestAt = Math.max(0L, sample.pts - clip.start());
                        }
                    }
                }

                packet.duration(Math.max(1L, duration));
                avcodec.av_packet_rescale_ts(packet, ReplayHistory.CLOCK, stream.time_base());
                ClipEncoder.check(avformat.av_interleaved_write_frame(output, packet));
            }

            LoggerFactory.getLogger(ClipMuxer.class).info("Replay timing: {} frames in {} ms, longest frame {} ms at {} ms",
                    frames, (clip.end() - clip.start()) / 1000L, longest / 1000L, longestAt / 1000L);
        } finally {
            avcodec.av_packet_free(packet);
        }
    }
}
