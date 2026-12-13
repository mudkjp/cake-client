package dev.mudkip.cake.clip;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.bytedeco.javacpp.Loader;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Properties;

final class MediaRuntime {
    private static boolean ready;

    private MediaRuntime() {
    }

    static synchronized void load(Runnable downloading) throws Exception {
        if (MediaRuntime.ready) {
            return;
        }

        var platform = Loader.getPlatform();
        var manifest = new Properties();

        try (var input = MediaRuntime.class.getResourceAsStream("/cake-replay.properties")) {
            manifest.load(input);
        }

        var paths = manifest.stringPropertyNames().stream()
                .filter(path -> path.endsWith("-" + platform + ".jar") || path.endsWith("-" + platform + "-gpl.jar"))
                .sorted().toList();

        if (paths.size() != 2) {
            throw new IOException("Unsupported replay platform: " + platform);
        }

        var directory = FabricLoader.getInstance().getConfigDir().resolve("cake/natives");
        Files.createDirectories(directory);
        var announced = false;

        for (var path : paths) {
            var target = directory.resolve(Path.of(path).getFileName());
            var expected = manifest.getProperty(path);

            if (!MediaRuntime.matches(target, expected)) {
                if (!announced) {
                    downloading.run();
                    announced = true;
                }

                var request = HttpRequest.newBuilder(URI.create("https://repo.maven.apache.org/maven2/org/bytedeco/" + path))
                        .timeout(Duration.ofMinutes(3)).build();
                var temporary = Files.createTempFile(directory, "replay", ".part");

                try (var client = HttpClient.newHttpClient()) {
                    var response = client.send(request, HttpResponse.BodyHandlers.ofFile(temporary));

                    if (response.statusCode() != 200 || !MediaRuntime.matches(temporary, expected)) {
                        throw new IOException("Could not verify " + target.getFileName());
                    }

                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temporary);
                }
            }

            FabricLauncherBase.getLauncher().addToClassPath(target, "org.bytedeco.");
        }

        MediaRuntime.ready = true;
    }

    private static boolean matches(Path path, String expected) throws Exception {
        if (!Files.isRegularFile(path)) {
            return false;
        }

        var digest = MessageDigest.getInstance("SHA-256");

        try (var input = Files.newInputStream(path)) {
            var buffer = new byte[65536];
            int length;

            while ((length = input.read(buffer)) > 0) {
                digest.update(buffer, 0, length);
            }
        }

        return HexFormat.of().formatHex(digest.digest()).equals(expected);
    }
}
