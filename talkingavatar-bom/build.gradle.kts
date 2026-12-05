plugins {
    `java-platform`
    `maven-publish`
    signing
}

description = "talkingavatar-bom: aligns the versions of all TalkingAvatarSDK artifacts"

dependencies {
    constraints {
        api(project(":avatar-core"))
        api(project(":avatar-ui"))
        api(project(":avatar-audio"))
        api(project(":avatar-renderer-filament"))
        api(project(":talkingavatar"))
    }
}

publishing {
    publications {
        create<MavenPublication>("bom") {
            from(components["javaPlatform"])
            artifactId = "talkingavatar-bom"
            pom {
                name.set("TalkingAvatarSDK BOM")
                description.set(project.description)
                val slug = "elumalai-oorsevagan/talking-avatar-sdk"
                url.set("https://github.com/$slug")
                licenses { license { name.set("The Apache License, Version 2.0"); url.set("https://www.apache.org/licenses/LICENSE-2.0.txt"); distribution.set("repo") } }
                developers { developer { id.set("elumalai-oorsevagan"); name.set("Elumalai"); url.set("https://github.com/elumalai-oorsevagan") } }
                scm {
                    url.set("https://github.com/$slug")
                    connection.set("scm:git:https://github.com/$slug.git")
                    developerConnection.set("scm:git:ssh://git@github.com/$slug.git")
                }
            }
        }
    }
    repositories {
        maven { name = "local"; url = uri(rootProject.layout.buildDirectory.dir("repo")) }
        providers.environmentVariable("GITHUB_TOKEN").orNull?.let { token ->
            maven {
                name = "GitHubPackages"
                url = uri("https://maven.pkg.github.com/elumalai-oorsevagan/talking-avatar-sdk")
                credentials { username = providers.environmentVariable("GITHUB_ACTOR").orNull; password = token }
            }
        }
    }
}

providers.gradleProperty("signingInMemoryKey").orNull?.takeIf { it.isNotBlank() }?.let { key ->
    signing {
        useInMemoryPgpKeys(key, providers.gradleProperty("signingInMemoryKeyPassword").orNull)
        sign(publishing.publications)
    }
}
