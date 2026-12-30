import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.tasks.GenerateModuleMetadata
import org.gradle.language.jvm.tasks.ProcessResources

plugins {
    id("gg.grounds.paper-conventions")
    `maven-publish`
}

configurations { testImplementation { extendsFrom(compileOnly.get()) } }

repositories { maven("https://repo.papermc.io/repository/maven-public/") }

dependencies {
    implementation(project(":common"))
    implementation("gg.grounds:cinematic-editor:0.11.0")
    implementation("gg.grounds:cinematic-paper:0.11.0")
    implementation("gg.grounds:dialogue-json:2.2.0-rc.2")
    implementation("gg.grounds:dialogue-core:2.2.0-rc.2")
    compileOnly("io.netty:netty-transport:4.2.20.Final")
    implementation("gg.grounds:resourcepacks-npc-runtime:1.3.0")
    runtimeOnly("gg.grounds:resourcepacks-dialogue-runtime:1.7.0-rc.1")
    implementation("gg.grounds:scene-interaction:0.4.4")
    implementation("gg.grounds:library-i18n:0.4.4")
    compileOnly("de.eintosti:buildsystem-api:4.0.0")

    testImplementation("org.mockbukkit.mockbukkit:mockbukkit-v26.1.2:4.115.0")
    testImplementation("org.mockito:mockito-core:5.24.0")
    testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.named("build") { dependsOn("shadowJar") }

tasks.named("jar") { enabled = false }

tasks.withType<ProcessResources>().configureEach {
    inputs.property("version", project.version)
    filesMatching("plugin.yml") { expand(mapOf("VERSION" to project.version)) }
}

val paperShadowJar =
    tasks.named<ShadowJar>("shadowJar") {
        archiveBaseName.set("${rootProject.name}-${project.name}")
        archiveClassifier.set("")
        archiveVersion.set("")
        exclude("META-INF/maven/**")
    }

tasks.withType<Test>().configureEach {
    dependsOn(paperShadowJar)
    doFirst {
        systemProperty(
            "paper.shadowJar",
            paperShadowJar.get().archiveFile.get().asFile.absolutePath,
        )
    }
}

tasks.withType<GenerateModuleMetadata>().configureEach { enabled = false }

publishing {
    publications {
        withType<MavenPublication>().configureEach {
            artifactId = "plugin-scene-editor-paper"
            setArtifacts(listOf(paperShadowJar))
            pom {
                name.set("Grounds Scene Editor Paper")
                description.set("Paper scene authoring for Grounds build servers")
            }
        }
    }
}

// Keep the publishing artifact version with its catalog when bundled into a host JAR.
tasks.named<org.gradle.language.jvm.tasks.ProcessResources>("processResources") {
    inputs.property("permissionManifestVersion", project.version.toString())
    filesMatching("META-INF/grounds/permissions/*.json") {
        expand("version" to project.version.toString())
    }
}
