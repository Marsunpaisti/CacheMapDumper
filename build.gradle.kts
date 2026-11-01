plugins {
    id("com.github.johnrengelman.shadow") version "8.1.1"
    java
}

group = "osrs.dev"
version = "1.0-SNAPSHOT"

repositories {
    mavenLocal()
    maven {
        url = uri("https://repo.runelite.net")
    }
    mavenCentral()
}

val TaskContainer.publishToMavenLocal: TaskProvider<DefaultTask>
    get() = named<DefaultTask>("publishToMavenLocal")

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.9.1"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    implementation("org.projectlombok:lombok:1.18.24")
    annotationProcessor("org.projectlombok:lombok:1.18.24")
    // Cache exports must use a reproducible decoder; also recorded by ItemDefinitionDumper.
    implementation(group = "net.runelite", name = "cache", version = "1.13.1")
    implementation("com.google.code.gson:gson:2.8.9")
    implementation("com.formdev:flatlaf:2.4")
    implementation("com.google.guava:guava:32.0.0-android")
    implementation("org.apache.commons:commons-collections4:4.3")
    implementation("commons-beanutils:commons-beanutils:1.9.4")
    implementation("org.apache.commons:commons-configuration2:2.10.1")
    implementation("org.roaringbitmap:RoaringBitmap:1.3.0")

    // SLF4J and Logback
    implementation("org.slf4j:slf4j-api:2.0.9")
    implementation("ch.qos.logback:logback-classic:1.4.11")
}


tasks {
    register<JavaExec>("dumpItems") {
        group = "application"
        description = "Export all cache item definitions and RuneLite item/equipment stats"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("osrs.dev.dumper.ItemDefinitionDumper")
        maxHeapSize = "1g"
    }

    register<JavaExec>("dumpNpcs") {
        group = "application"
        description = "Export all cache NPC definitions and animation timings"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("osrs.dev.dumper.NpcDefinitionDumper")
        maxHeapSize = "1g"
    }

    register<JavaExec>("dumpSprites") {
        group = "application"
        description = "Export every cache sprite as a PNG"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("osrs.dev.dumper.SpriteDumper")
        maxHeapSize = "1g"
    }

    register<JavaExec>("dumpItemIcons") {
        group = "application"
        description = "Render every named item's inventory icon from its model"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("osrs.dev.dumper.ItemIconDumper")
        maxHeapSize = "2g"
    }

    register<JavaExec>("dumpNpcImages") {
        group = "application"
        description = "Render a still picture of every named NPC from its models"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("osrs.dev.dumper.NpcImageDumper")
        maxHeapSize = "2g"
    }

    register<JavaExec>("dumpRenderData") {
        group = "application"
        description = "Export models, animation frames, definitions and region terrain for a 3D viewer"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("osrs.dev.dumper.RenderDataDumper")
        maxHeapSize = "4g"
    }

    register<JavaExec>("dumpFullCollision") {
        group = "application"
        description = "Export static 32-bit collision flags from an existing game cache"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("osrs.dev.dumper.FullCollisionDumper")
        maxHeapSize = "4g"
    }

    register<Copy>("copyCompileDeps") {
        into("./build/deps/")
        from(configurations["compileClasspath"])
    }

    build {
        finalizedBy("shadowJar")
    }
    jar {
        manifest {
            attributes(mutableMapOf("Main-Class" to "osrs.dev.Main"))
        }
    }
    shadowJar {
        archiveClassifier.set("shaded")
        isZip64 = true
    }
    test {
        useJUnitPlatform()
    }
}
