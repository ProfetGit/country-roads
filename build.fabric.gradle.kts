plugins {
    id("net.fabricmc.fabric-loom")
}

val mc = stonecutter.current.version
val modId = property("mod.id") as String

version = "${property("mod.version")}+$mc-fabric"
group = property("mod.group") as String
base.archivesName = modId

repositories {
    maven("https://maven.terraformersmc.com/") {
        name = "TerraformersMC"
        content { includeGroup("com.terraformersmc") }
    }
}

dependencies {
    compileOnly("com.terraformersmc:modmenu:${property("deps.modmenu")}") { isTransitive = false }
    minecraft("com.mojang:minecraft:$mc")
    implementation("net.fabricmc:fabric-loader:${property("deps.fabric_loader")}")
    implementation("net.fabricmc.fabric-api:fabric-api:${property("deps.fabric_api")}")

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // boots Minecraft's classes and registries (and this mod's mixins) inside JUnit, no window, no world
    testImplementation("net.fabricmc:fabric-loader-junit:${property("deps.fabric_loader")}")
}

// worldgen tests (src/test) are written against 26.3's API: `./gradlew :26.3-fabric:test`
tasks.test {
    useJUnitPlatform()
    enabled = mc == "26.3"
    maxHeapSize = "3G"
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
tasks.named("compileTestJava") { enabled = mc == "26.3" }

loom {
    runs.named("server") {
        server()
        runDir = "run-server"
    }
    runs.named("client") {
        client()
        runDir = "run"
        programArgs("--username", "Surveyor")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 25
    options.encoding = "UTF-8"
}

tasks.processResources {
    val props = mapOf(
        "version" to project.version.toString(),
        "mc" to mc,
        "name" to project.property("mod.name"),
        "description" to project.property("mod.description"),
        "author" to project.property("mod.author"),
        "homepage" to project.property("mod.homepage"),
        "fabric_loader" to project.property("deps.fabric_loader"),
        "mc_range" to ((findProperty("deps.mc_range") as String?) ?: "~$mc"),
        "java" to "25",
    )
    inputs.properties(props)
    exclude("META-INF/neoforge.mods.toml", "META-INF/mods.toml", "countryroads.chunkdata.mixins.json")
    filesMatching("fabric.mod.json") { expand(props) }
    // 26.2: recipe_unlocked takes `recipe`, not `recipes` (src/legacy)
    if (mc == "26.2" || mc == "26.1.2") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        from(rootProject.file("src/legacy/26.2/resources"))
    }
}

tasks.named<Jar>("jar") {
    from(rootProject.file("LICENSE"))
}

// 26.1.2 is older than the 26.2 names the sources use: dev/renames.json + renames-common.json entries for "<26.2"
if (mc == "26.1.2" || mc == "26.4") {
    extra["mcVersion"] = mc
    apply(from = rootProject.file("../../tools/Backport/renames.gradle.kts"))
}

// The shared Profet settings screen, nested in the jar (tools/ProfetSettings/STATUS.md); 26.3 only for now
if (mc == "26.3" || mc == "26.4") apply(from = rootProject.file("../../tools/ProfetSettings/mod/consumer.gradle.kts"))
