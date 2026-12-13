package dev.mudkip.cake.profile;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import jdk.jfr.Recording;
import jdk.jfr.ValueDescriptor;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class ProfileArchive {
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS").withZone(ZoneId.systemDefault());
    private static final Set<String> EVENT_FIELDS = Set.of("startTime", "duration", "eventThread", "stackTrace");

    private final LongStream.Builder times;
    private final DoubleSummaryStatistics cpu;
    private final StringBuilder metrics;
    private final StringBuilder row;
    private List<String> columns;
    private long windowAndAcquireNs;
    private long presentAndCleanupNs;
    private long threadAllocatedBytes;
    private long threadCpuNs;
    private long hudTextLookups;
    private long hudTextHits;
    private long acquireNs;
    private long presentNs;
    private long limiterNs;
    private long gcPauseNs;
    private long longestPauseNs;
    private long lostBytes;
    private int lastFrame;

    ProfileArchive() {
        this.times = LongStream.builder();
        this.cpu = new DoubleSummaryStatistics();
        this.metrics = new StringBuilder("epochNs,metric,value\n");
        this.row = new StringBuilder();
        this.columns = List.of();
    }

    Path write(Recording recording, JsonObject details) throws IOException {
        var directory = Files.createDirectories(FabricLoader.getInstance().getGameDir().resolve("cake-profiles"));
        var target = directory.resolve("cake-" + TIMESTAMP.format(recording.getStartTime()) + ".zip");
        var staging = Files.createTempDirectory(directory, ".recording-");
        var raw = staging.resolve("raw.jfr");
        var profile = staging.resolve("profile.jfr");
        var archive = staging.resolve("profile.zip");

        try {
            recording.dump(raw);

            try (var output = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(archive)))) {
                output.setLevel(3);
                output.putNextEntry(new ZipEntry("frames.csv"));
                var frames = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8));
                var settings = recording.getSettings();

                try (var input = new RecordingFile(raw)) {
                    input.write(profile, event -> {
                        var name = event.getEventType().getName();

                        if (!name.equals("cake.Frame") && !"true".equals(settings.get(name + "#enabled"))) {
                            return false;
                        }

                        this.collect(event, name, frames);
                        return !ProfileRecording.IO_EVENTS.contains(name);
                    });
                }

                frames.flush();
                output.putNextEntry(new ZipEntry("metrics.csv"));
                output.write(this.metrics.toString().getBytes(StandardCharsets.UTF_8));
                output.putNextEntry(new ZipEntry("summary.json"));
                var summary = this.summarize(details);
                summary.addProperty("recordingStart", recording.getStartTime().toString());
                summary.addProperty("recordingEnd", recording.getStopTime().toString());
                summary.add("environment", details);
                var json = new GsonBuilder().setPrettyPrinting().create().toJson(summary);
                output.write(json.getBytes(StandardCharsets.UTF_8));
                output.putNextEntry(new ZipEntry("profile.jfr"));
                Files.copy(profile, output);
            }

            return Files.move(archive, target);
        } finally {
            Files.deleteIfExists(raw);
            Files.deleteIfExists(profile);
            Files.deleteIfExists(archive);
            Files.deleteIfExists(staging);
        }
    }

    private void collect(RecordedEvent event, String name, BufferedWriter frames) {
        var time = event.getStartTime();
        var timestamp = time.getEpochSecond() * 1_000_000_000L + time.getNano();

        switch (name) {
            case "cake.Frame" -> this.writeFrame(event, timestamp, frames);
            case "jdk.CPULoad" -> {
                var process = 100.0D * (event.getFloat("jvmUser") + event.getFloat("jvmSystem"));

                if (Double.isFinite(process)) {
                    this.cpu.accept(process);
                }

                this.metrics.append(timestamp).append(",processCpuPercent,").append(process).append('\n');
                this.metrics.append(timestamp).append(",systemCpuPercent,").append(100.0D * event.getFloat("machineTotal")).append('\n');
            }
            case "jdk.GCHeapMemoryUsage" -> {
                this.metrics.append(timestamp).append(",heapUsedBytes,").append(event.getLong("used")).append('\n');
                this.metrics.append(timestamp).append(",heapCommittedBytes,").append(event.getLong("committed")).append('\n');
            }
            case "jdk.PhysicalMemory" -> this.metrics.append(timestamp).append(",systemUsedBytes,").append(event.getLong("usedSize")).append('\n');
            case "jdk.DirectBufferStatistics" -> this.metrics.append(timestamp).append(",directBufferBytes,").append(event.getLong("memoryUsed")).append('\n');
            case "jdk.FileRead", "jdk.FileWrite", "jdk.FileForce", "jdk.SocketRead", "jdk.SocketWrite" -> {
                this.metrics.append(timestamp).append(',').append(name).append("Ns,").append(event.getDuration().toNanos()).append('\n');

                if (!name.equals("jdk.FileForce")) {
                    var bytes = event.getLong(name.endsWith("Read") ? "bytesRead" : "bytesWritten");
                    this.metrics.append(timestamp).append(',').append(name).append("Bytes,").append(bytes).append('\n');
                }
            }
            case "jdk.GCPhasePause" -> {
                var duration = event.getDuration().toNanos();
                this.gcPauseNs += duration;
                this.longestPauseNs = Math.max(this.longestPauseNs, duration);
                this.metrics.append(timestamp).append(",gcPauseNs,").append(duration).append('\n');
            }
            case "jdk.DataLoss" -> this.lostBytes += event.getLong("amount");
        }
    }

    private void writeFrame(RecordedEvent event, long timestamp, BufferedWriter frames) {
        try {
            if (this.columns.isEmpty()) {
                this.columns = event.getFields().stream().map(ValueDescriptor::getName).filter(field -> !EVENT_FIELDS.contains(field)).toList();
                frames.write("epochNs," + String.join(",", this.columns) + "\n");
            }

            this.times.add(event.getLong("frameNs"));
            this.threadAllocatedBytes += event.getLong("threadAllocatedBytes");
            this.threadCpuNs += event.getLong("threadCpuNs");
            this.hudTextLookups += event.getInt("hudTextLookups");
            this.hudTextHits += event.getInt("hudTextHits");
            this.acquireNs += event.getLong("acquireNs");
            this.presentNs += event.getLong("presentNs");
            this.windowAndAcquireNs += event.getLong("windowAndAcquireNs");
            this.presentAndCleanupNs += event.getLong("presentAndCleanupNs");
            this.limiterNs += event.getLong("limiterNs");
            this.lastFrame = Math.max(this.lastFrame, event.getInt("number"));
            this.row.setLength(0);
            this.row.append(timestamp);

            for (var column : this.columns) {
                this.row.append(',').append(event.<Object>getValue(column));
            }

            frames.write(this.row.append('\n').toString());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private JsonObject summarize(JsonObject details) {
        var summary = new JsonObject();
        var durations = this.times.build().sorted().toArray();
        var count = durations.length;
        summary.addProperty("frames", count);
        summary.addProperty("missingFrames", this.lastFrame - count);

        if (count > 0) {
            var total = Arrays.stream(durations).sum();
            var slowest = Math.max(1, (int) Math.ceil(count * 0.01D));
            var slowTotal = Arrays.stream(durations, count - slowest, count).sum();
            summary.addProperty("frameSeconds", total / 1_000_000_000.0D);
            summary.addProperty("averageFps", count * 1_000_000_000.0D / total);
            summary.addProperty("onePercentLowFps", slowest * 1_000_000_000.0D / slowTotal);

            for (var percentile : List.<Number>of(10, 50, 90, 95, 99, 99.9D)) {
                var index = (int) Math.ceil(count * percentile.doubleValue() / 100.0D) - 1;
                summary.addProperty("p" + percentile + "FrameMs", durations[index] / 1_000_000.0D);
            }

            summary.addProperty("worstFrameMs", durations[count - 1] / 1_000_000.0D);
            summary.addProperty("framesOver50ms", Arrays.stream(durations).filter(time -> time > 50_000_000L).count());
            summary.addProperty("averageWindowAndAcquireMs", this.windowAndAcquireNs / (count * 1_000_000.0D));
            summary.addProperty("averagePresentAndCleanupMs", this.presentAndCleanupNs / (count * 1_000_000.0D));
            summary.addProperty("averageAcquireMs", this.acquireNs / (count * 1_000_000.0D));
            summary.addProperty("averagePresentMs", this.presentNs / (count * 1_000_000.0D));
            summary.addProperty("averageLimiterMs", this.limiterNs / (count * 1_000_000.0D));
            summary.addProperty("gcPauseMsPerSecond", this.gcPauseNs * 1000.0D / total);

            if (this.hudTextLookups > 0L) {
                summary.addProperty("hudTextCacheHitPercent", this.hudTextHits * 100.0D / this.hudTextLookups);
            }

            if (this.threadCpuNs >= 0L) {
                summary.addProperty("averageRenderThreadCpuMs", this.threadCpuNs / (count * 1_000_000.0D));
            }

            if (this.threadAllocatedBytes >= 0L) {
                summary.addProperty("averageRenderThreadBytesPerFrame", this.threadAllocatedBytes / (double) count);
                summary.addProperty("renderThreadBytesPerSecond", this.threadAllocatedBytes * 1_000_000_000.0D / total);
            }

            if (details.has("refreshHz") && details.get("refreshHz").getAsDouble() > 0.0D) {
                var interval = 1_000_000_000.0D / details.get("refreshHz").getAsDouble();
                summary.addProperty("framesUnderHalfRefreshInterval", Arrays.stream(durations).filter(time -> time < interval * 0.5D).count());
                summary.addProperty("framesOverOneAndHalfRefreshIntervals", Arrays.stream(durations).filter(time -> time > interval * 1.5D).count());
            }
        }

        if (this.cpu.getCount() > 0) {
            summary.addProperty("averageProcessCpuPercent", this.cpu.getAverage());
            summary.addProperty("peakProcessCpuPercent", this.cpu.getMax());
        }

        summary.addProperty("totalGcPauseMs", this.gcPauseNs / 1_000_000.0D);
        summary.addProperty("longestGcPauseMs", this.longestPauseNs / 1_000_000.0D);
        summary.addProperty("jfrLostBytes", this.lostBytes);
        return summary;
    }
}
