import com.android.build.api.dsl.LibraryExtension

plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlinx.bcv)
}

apiValidation {
    // Only the published libraries carry a public API contract.
    ignoredProjects += listOf("sample-app", "talkingavatar", "talkingavatar-bom")
    nonPublicMarkers += "io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi"
}

val sdkGroup = providers.gradleProperty("SDK_GROUP").get()
val sdkVersion = providers.gradleProperty("SDK_VERSION").get()

/** Published SDK modules (the umbrella and BOM are configured in their own build files). */
val publishedLibraries = setOf("avatar-core", "avatar-ui", "avatar-audio", "avatar-renderer-filament", "talkingavatar")

/** Where `publishAllPublicationsToLocalRepository` writes; a real Maven target is a release decision (RELEASE.md). */
val localRepo = layout.buildDirectory.dir("repo")

allprojects {
    group = sdkGroup
    version = sdkVersion
}

subprojects {
    if (name !in publishedLibraries) return@subprojects
    plugins.withId("com.android.library") {
        apply(plugin = "maven-publish")
        apply(plugin = "signing")
        extensions.configure<LibraryExtension> {
            publishing {
                singleVariant("release") {
                    withSourcesJar()
                    withJavadocJar()
                }
            }
        }
        configureBinaryApiCheck(this@subprojects)
        afterEvaluate {
            extensions.configure<PublishingExtension> {
                publications {
                    create<MavenPublication>("release") {
                        from(components["release"])
                        artifactId = project.name
                        pom { configureSdkPom(project.description ?: project.name) }
                    }
                }
                sdkRepositories(this)
            }
            configureSigning(project)
        }
    }
}

val repoSlug = "elumalai-oorsevagan/talking-avatar-sdk"

/** POM fields shared by every artifact (Maven Central requires name, description, url, license, developers, scm). */
fun MavenPom.configureSdkPom(desc: String) {
    name.set("TalkingAvatarSDK ${desc.substringBefore(':')}")
    description.set(desc)
    url.set("https://github.com/$repoSlug")
    inceptionYear.set("2026")
    licenses {
        license {
            name.set("The Apache License, Version 2.0")
            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
            distribution.set("repo")
        }
    }
    developers {
        developer {
            id.set("elumalai-oorsevagan")
            name.set("Elumalai")
            url.set("https://github.com/elumalai-oorsevagan")
        }
    }
    scm {
        url.set("https://github.com/$repoSlug")
        connection.set("scm:git:https://github.com/$repoSlug.git")
        developerConnection.set("scm:git:ssh://git@github.com/$repoSlug.git")
    }
    issueManagement {
        system.set("GitHub Issues")
        url.set("https://github.com/$repoSlug/issues")
    }
    properties.put("minSdk", libs.versions.minSdk.get())
}

/**
 * Publishing targets:
 * - `local`: build/repo (always; consumer check, React Native wrapper bundle, GitHub Pages Maven repo)
 * - `GitHubPackages`: when GITHUB_ACTOR/GITHUB_TOKEN are set (GitHub Actions release workflow)
 */
fun sdkRepositories(publishing: PublishingExtension) = publishing.repositories {
    maven { name = "local"; url = uri(localRepo) }
    val token = providers.environmentVariable("GITHUB_TOKEN").orNull
    if (token != null) {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/$repoSlug")
            credentials {
                username = providers.environmentVariable("GITHUB_ACTOR").orNull
                password = token
            }
        }
    }
}

/**
 * Signs every publication when a key is provided (Maven Central requires signatures):
 * `-PsigningInMemoryKey=<ascii-armored key> -PsigningInMemoryKeyPassword=<pass>` or the
 * ORG_GRADLE_PROJECT_signingInMemoryKey / ..Password environment variables in CI. Unsigned otherwise.
 */
fun configureSigning(project: Project) {
    val key = project.providers.gradleProperty("signingInMemoryKey").orNull?.takeIf { it.isNotBlank() } ?: return
    val pass = project.providers.gradleProperty("signingInMemoryKeyPassword").orNull
    project.extensions.configure<SigningExtension> {
        useInMemoryPgpKeys(key, pass)
        sign(project.extensions.getByType<PublishingExtension>().publications)
    }
}

/**
 * Binary API check with JetBrains' binary-compatibility-validator (BCV). BCV 0.18 only auto-detects the
 * `kotlin-android` plugin, not AGP 9's built-in Kotlin, so its tasks are wired here to the compiled release
 * classes. `./gradlew apiDump` writes `<module>/api/<module>.api`; `apiCheck` (run by `check`) fails on drift.
 */
fun configureBinaryApiCheck(project: Project) = with(project) {
    if (name == "talkingavatar") return@with // umbrella: no code
    val bcvRuntime = configurations.create("bcvRuntime") { isCanBeConsumed = false; isTransitive = true }
    dependencies.add(bcvRuntime.name, "org.jetbrains.kotlinx:binary-compatibility-validator:${libs.versions.bcv.get()}")
    dependencies.add(bcvRuntime.name, "org.jetbrains.kotlin:kotlin-metadata-jvm:2.2.10") // BCV declares it compileOnly
    val classes = layout.buildDirectory.dir("intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes")
    val apiBuild = tasks.register<kotlinx.validation.KotlinApiBuildTask>("apiBuild") {
        group = "verification"
        description = "Builds the binary API dump of the release classes."
        dependsOn("compileReleaseKotlin")
        inputClassesDirs.from(classes)
        runtimeClasspath.from(bcvRuntime)
        outputApiFile.set(layout.buildDirectory.file("api/${project.name}.api"))
    }
    tasks.register<Sync>("apiDump") {
        group = "verification"
        description = "Writes the binary public API to api/${project.name}.api (commit it)."
        from(apiBuild.flatMap { it.outputApiFile })
        into(layout.projectDirectory.dir("api"))
    }
    val apiCheck = tasks.register<kotlinx.validation.KotlinApiCompareTask>("apiCheck") {
        group = "verification"
        description = "Fails if the binary public API differs from api/${project.name}.api."
        projectApiFile.set(layout.projectDirectory.file("api/${project.name}.api"))
        generatedApiFile.set(apiBuild.flatMap { it.outputApiFile })
    }
    tasks.matching { it.name == "check" }.configureEach { dependsOn(apiCheck) }
}
