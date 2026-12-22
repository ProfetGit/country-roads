plugins {
    id("net.neoforged.moddev")
}

val mc = stonecutter.current.version
val modId = property("mod.id") as String
val mcNext = mc.split(".").let { "${it[0]}.${it[1].toInt() + 1}" }

version = "${property("mod.version")}+$mc-neoforge"
group = property("mod.group") as String
base.archivesName = modId

neoForge {
    version = property("deps.neoforge") as String

    runs {
        register("client") {
            client()
            gameDirectory = file("run/")
            programArguments.addAll("--username", "Surveyor")
        }
    }

    mods {
        register(modId) {
            sourceSet(sourceSets["main"])
        }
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
    exclude("fabric.mod.json", "META-INF/mods.toml")
    val props = mapOf(
        "version" to project.version.toString(),
        "mc" to mc,
        "mc_next" to mcNext,
        "name" to project.property("mod.name"),
        "description" to project.property("mod.description"),
        "author" to project.property("mod.author"),
        "homepage" to project.property("mod.homepage"),
    )
    inputs.properties(props)
    filesMatching("META-INF/neoforge.mods.toml") { expand(props) }
    // NeoForge renamed its HUD layer event in 26.4.0.8: older builds get a clear message instead of a crash
    if (mc == "26.4") doLast {
        destinationDir.resolve("META-INF/neoforge.mods.toml").appendText("\n[[dependencies.countryroads]]\nmodId = \"neoforge\"\ntype = \"required\"\nversionRange = \"[26.4.0.8-beta,)\"\nordering = \"NONE\"\nside = \"BOTH\"\n")
    }
    // 26.2: recipe_unlocked takes `recipe`, not `recipes` (src/legacy)
    if (mc == "26.2" || mc == "26.1.2") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        from(rootProject.file("src/legacy/26.2/resources"))
    }
}

tasks.named<Jar>("jar") {
    from(rootProject.file("LICENSE"))
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

// 26.1.2 is older than the 26.2 names the sources use: dev/renames.json + renames-common.json entries for "<26.2"
if (mc == "26.1.2" || mc == "26.4") {
    extra["mcVersion"] = mc
    apply(from = rootProject.file("../../tools/Backport/renames.gradle.kts"))
}

// The shared Profet settings screen, nested in the jar (tools/ProfetSettings/STATUS.md); 26.3 only for now
if (mc == "26.3" || mc == "26.4") apply(from = rootProject.file("../../tools/ProfetSettings/mod/consumer.gradle.kts"))
