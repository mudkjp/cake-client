import me.modmuss50.mpp.ReleaseType
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.jvm.tasks.Jar
import org.gradle.language.jvm.tasks.ProcessResources
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    id("dev.architectury.loom") version "1.17.495"
    id("me.modmuss50.mod-publish-plugin") version "2.0.0"
}

val loaderName = loom.platform.get().name.lowercase()
val obfuscated = !(findProperty("fabric.loom.disableObfuscation")?.toString()?.toBoolean() ?: false)
val javaVersion = (property("mod.java_version") as String).toInt()
val minecraftDependency = property("mod.minecraft_dependency") as String
val fabricLoaderVersion = property("deps.fabric_loader") as String
val owoVersion = property("deps.owo") as String
val publishing = gradle.startParameter.taskNames.any {
    it.endsWith("publishMods") || it.endsWith("publishAllVersions")
}
val modrinthBuild = findProperty("modrinth")?.toString()?.toBoolean() ?: publishing

if (publishing && !modrinthBuild) {
    throw GradleException("Modrinth publishing requires -Pmodrinth=true")
}

base {
    archivesName = "cake-client"
}

group = "dev.mudkip"
version = "${property("mod.version")}+${stonecutter.current.version}-$loaderName"

stonecutter {
    constants {
        match(loaderName, "fabric")
        put("modrinth", modrinthBuild)
    }
}

val generatedMain = layout.buildDirectory.dir("generated/stonecutter/main").get().asFile

sourceSets.main {
    java.setSrcDirs(listOf(generatedMain.resolve("java")))
    resources.setSrcDirs(listOf(generatedMain.resolve("resources")))
}

tasks.named("compileJava") {
    dependsOn("stonecutterGenerate")
}

tasks.named<ProcessResources>("processResources") {
    dependsOn("stonecutterGenerate")
}

tasks.withType<Jar>().matching { it.name == "sourcesJar" }.configureEach {
    dependsOn("stonecutterGenerate")

    if (modrinthBuild) {
        exclude("dev/mudkip/cake/badge/BadgeService.java")
    }
}

repositories {
    mavenCentral()
    maven("https://maven.terraformersmc.com/")

    maven {
        name = "VendoredLibraries"
        url = uri(rootProject.file("libs/maven"))
    }

    exclusiveContent {
        forRepository {
            maven("https://api.modrinth.com/maven")
        }

        filter {
            includeGroup("maven.modrinth")
        }
    }
}

val modConfiguration = if (obfuscated) "modImplementation" else "implementation"
val embeddedLibraries = configurations.create("embeddedLibraries")
val replayNatives = configurations.create("replayNatives") { isTransitive = false }
val replayPlatforms = listOf("linux-x86_64", "linux-arm64", "windows-x86_64", "macosx-x86_64", "macosx-arm64")
val javaCpp = "org.bytedeco:javacpp:1.5.12"
val ffmpeg = "org.bytedeco:ffmpeg:7.1.1-1.5.12"

dependencies {
    minecraft("com.mojang:minecraft:${stonecutter.current.version}")

    if (obfuscated) {
        "mappings"(loom.officialMojangMappings())
    }

    add(modConfiguration, "net.fabricmc:fabric-loader:${property("deps.fabric_loader")}")
    add(modConfiguration, "net.fabricmc.fabric-api:fabric-api:${property("deps.fabric_api")}")
    add(modConfiguration, "com.terraformersmc:modmenu:${property("deps.modmenu")}")

    implementation("io.wispforest:owo-lib:${owoVersion}")
    include("io.wispforest:owo-lib:${owoVersion}")

    implementation("com.github.CrashSystemZ:jDRPC:1.0.0")
    include("com.github.CrashSystemZ:jDRPC:1.0.0")

    implementation("dev.mudkip:compresso-core:1.1.0")
    implementation("com.github.usefulness:webp-imageio:0.11.0")
    embeddedLibraries("dev.mudkip:compresso-core:1.1.0")
    embeddedLibraries("com.github.usefulness:webp-imageio:0.11.0")

    for (binding in listOf(javaCpp, ffmpeg)) {
        implementation(binding)
        embeddedLibraries(binding) { isTransitive = false }
    }

    for (platform in replayPlatforms) {
        replayNatives("$javaCpp:$platform")
        replayNatives("$ffmpeg:$platform-gpl")
    }

    compileOnly("org.jspecify:jspecify:1.0.0")
}

val replayManifest = tasks.register("replayManifest") {
    val manifest = layout.buildDirectory.file("generated/replay/cake-replay.properties")
    inputs.files(replayNatives)
    outputs.file(manifest)
    doLast {
        val entries = replayNatives.files.sortedBy { it.name }.map { artifact ->
            val dependency = if (artifact.name.startsWith("ffmpeg-")) ffmpeg else javaCpp
            val (_, name, version) = dependency.split(':')
            val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(artifact.readBytes()))
            "$name/$version/${artifact.name}=$hash"
        }
        manifest.get().asFile.writeText(entries.joinToString("\n"))
    }
}

loom {
    runConfigs.configureEach {
        generateRunConfig.set(true)
        environmentVars.put("GDK_BACKEND", "wayland")
    }
}

tasks.withType<JavaExec>().configureEach {
    doFirst {
        workingDir.mkdirs()
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(javaVersion)
    }

    withSourcesJar()
}

tasks.processResources {
    from(replayManifest)
    val properties = mapOf(
        "version" to project.version,
        "loader_version" to fabricLoaderVersion,
        "jdk_version" to javaVersion,
        "minecraft_dependency" to minecraftDependency
    )

    inputs.properties(properties)

    filesMatching("fabric.mod.json") {
        expand(properties)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = javaVersion
    options.compilerArgs.addAll(
        listOf(
            "-Xlint:all",
            "-Xlint:-classfile",
            "-Xlint:-processing",
            "-Xlint:-serial"
        )
    )
}

tasks.jar {
    inputs.files(embeddedLibraries)

    from(provider {
        embeddedLibraries.map { zipTree(it) }
    }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "module-info.class", "META-INF/versions/*/module-info.class")
        rename("LICENSE", "LICENSE_webp-imageio")
        rename("NOTICE", "NOTICE_webp-imageio")
    }

    from(rootProject.file("LICENSE")) {
        rename { "${it}_cake" }
    }

    from(rootProject.file("libs/jdrpc-LICENSE.txt")) {
        rename { "LICENSE_jdrpc" }
    }
}

val publishJar = if (obfuscated) tasks.named<AbstractArchiveTask>("remapJar") else tasks.named<AbstractArchiveTask>("jar")
val publishSourcesJar = if (obfuscated) tasks.named<AbstractArchiveTask>("remapSourcesJar") else tasks.named<AbstractArchiveTask>("sourcesJar")

val prismModsDir = providers.gradleProperty("prismModsDir")
    .orElse("${System.getProperty("user.home")}/.var/app/org.prismlauncher.PrismLauncher/data/PrismLauncher/instances/Survival/minecraft/mods")

tasks.register("copyToPrism") {
    group = "deployment"
    description = "Builds the mod and copies the jar into the Prism Launcher Survival mods folder"
    dependsOn(publishJar)

    val archiveFile = publishJar.flatMap { it.archiveFile }
    inputs.file(archiveFile)

    doLast {
        val modsDir = file(prismModsDir.get())
        val source = archiveFile.get().asFile
        val targetName = source.name

        modsDir.mkdirs()

        modsDir.listFiles { file ->
            file.isFile && file.name.startsWith("cake-client-") && file.extension == "jar" && file.name != targetName
        }?.forEach { it.delete() }

        val staging = modsDir.resolve(".$targetName.tmp")
        source.copyTo(staging, overwrite = true)
        Files.move(
            staging.toPath(),
            modsDir.resolve(targetName).toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE
        )
    }
}

publishMods {
    file = publishJar.flatMap { it.archiveFile }
    additionalFiles.from(publishSourcesJar.flatMap { it.archiveFile })
    displayName = "Cake Client ${project.version}"
    version = project.version.toString()
    type = providers.environmentVariable("RELEASE_TYPE").map { ReleaseType.valueOf(it) }.orElse(ReleaseType.STABLE)
    changelog = providers.environmentVariable("CHANGELOG").orElse("No changelog provided.")
    modLoaders.add(loaderName)

    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "cake-client"
        minecraftVersions.add(stonecutter.current.version)
        requires("fabric-api")
        optional("modmenu")
        embeds("owo-lib")
    }
}
