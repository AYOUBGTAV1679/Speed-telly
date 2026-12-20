plugins {
    alias(libs.plugins.kotlin.jvm)
    id("net.weavemc.gradle")
}

group = "dev.stb.link"
version = "1.0"

weave {
    configure {
        name = "StbLink"
        modId = "dev.stb.link"
        entryPoints = listOf("dev.stb.link.StbLink")
        mixinConfigs = listOf("stblink.mixins.json")
        mcpMappings()
    }
    version("1.8.9")
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(libs.weave.internals)
    implementation(libs.weave.loader)
    implementation("net.weavemc.api:v1_8:${libs.versions.weave.get()}")
}

kotlin {
    jvmToolchain(8)
}
