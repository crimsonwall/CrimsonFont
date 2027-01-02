import org.gradle.api.tasks.compile.JavaCompile
import org.zaproxy.gradle.addon.AddOnStatus

plugins {
    id("java-library")
    alias(libs.plugins.spotless)
    alias(libs.plugins.zaproxy.addon)
    alias(libs.plugins.zaproxy.common)
}

description = "Replaces every font on websites proxied through ZAP with a font of your choice."

// The Automation Framework add-on is used only for the optional job; if the automation add-on is
// not installed ZAP simply does not load ExtensionCrimsonFontAutomation.
val automationAddonJar =
    providers.gradleProperty("automationAddonJar").getOrElse(
        "${System.getProperty("user.home")}/.ZAP/plugin/automation-beta-0.62.0.zap",
    )

zapAddOn {
    addOnName.set("Crimson Font")
    addOnStatus.set(AddOnStatus.BETA)

    manifest {
        zapVersion.set("2.17.0")
        author.set("Renico Koen / CrimsonWall")
        url.set("https://github.com/crimsonwall/crimsonfont")
        helpSet {
            baseName.set("com.crimsonwall.crimsonfont.resources.help.helpset")
        }
        extensions {
            register("com.crimsonwall.crimsonfont.ExtensionCrimsonFont")
            register("com.crimsonwall.crimsonfont.af.ExtensionCrimsonFontAutomation") {
                classnames {
                    allowed.set(listOf("com.crimsonwall.crimsonfont.af"))
                }
                dependencies {
                    addOns {
                        register("automation") {
                            version.set(">= 0.62.0")
                        }
                    }
                }
            }
        }
        pscanrules {
            register("com.crimsonwall.crimsonfont.scan.CrimsonFontPassiveScanner")
        }
    }
}

tasks.named<JavaCompile>("compileJava") {
    doFirst {
        if (!file(automationAddonJar).exists()) {
            throw GradleException(
                "Automation add-on jar not found: $automationAddonJar. " +
                    "Set -PautomationAddonJar=<path> to the automation add-on .zap file.",
            )
        }
    }
}

repositories {
    mavenCentral()
}

group = "org.zaproxy.addon"

// Compilation: the ZAP common plugin adds -Xlint:all -Werror -parameters, so warnings fail the
// build on purpose. Nothing is filtered out here.
configure<JavaPluginExtension> {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    compileOnly("org.zaproxy:zap:2.17.0")
    compileOnly(files(automationAddonJar))
    compileOnly("com.fasterxml.jackson.core:jackson-annotations:2.18.2")
    compileOnly("biz.aQute.bnd:biz.aQute.bnd.annotation:7.2.3")
    compileOnly("com.google.code.findbugs:findbugs-annotations:3.0.1")

    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("org.zaproxy:zap:2.17.0")
    testImplementation("com.fasterxml.jackson.core:jackson-annotations:2.18.2")
    testImplementation(files(automationAddonJar))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Loading ZAP's global Constant takes a lock on the ZAP home directory, which would clash
    // with a running ZAP instance (and with other tests). Point the test JVM at a throw-away
    // home so options panels can be constructed headlessly.
    val zapTestHome = layout.buildDirectory.dir("test-zap-home").get().asFile
    systemProperty("user.home", zapTestHome.absolutePath)
    systemProperty("java.awt.headless", "true")
    doFirst { zapTestHome.mkdirs() }
}

spotless {
    java {
        clearSteps()
        licenseHeader(
            """
            /*
             * CrimsonFont - replaces the fonts of proxied websites in ZAP.
             *
             * Renico Koen / Crimson Wall / 2026.
             *
             * Licensed under the Apache License, Version 2.0 (the "License");
             * you may not use this file except in compliance with the License.
             * You may obtain a copy of the License at
             *
             *     http://www.apache.org/licenses/LICENSE-2.0
             *
             * Unless required by applicable law or agreed to in writing, software
             * distributed under the License is distributed on an "AS IS" BASIS,
             * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
             * See the License for the specific language governing permissions and
             * limitations under the License.
             */
            """.trimIndent(),
        )
    }
}

// The zaproxy plugin also checks the format of each properties file. Gradle caches and build
// output of each level are not source, for example buildSrc/.gradle in a fresh copy.
spotless {
    format("properties") {
        targetExclude(
            "**/Messages_*_*.properties",
            "**/gradle.properties",
            "**/gradle-wrapper.properties",
            "**/.gradle/**",
            "**/build/**",
        )
    }
}
