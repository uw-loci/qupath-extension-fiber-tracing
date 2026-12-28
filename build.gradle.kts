plugins {
    // Builds the -all.jar that gets installed. Today it bundles nothing beyond our own
    // classes: every dependency below is supplied by QuPath.
    id("com.gradleup.shadow") version "8.3.5"
    // QuPath Gradle extension convention plugin (from the settings plugin).
    id("qupath-conventions")
}

// Configure the extension
qupathExtension {
    name = "qupath-extension-fiber-tracing"
    group = "io.github.uw-loci"
    version = "0.4.0"
    description = "Fiber Tracing: traces collagen fibers in QuPath image regions with a choice of tracers (FIRE via tme-quant, Flow, Centerline) run by a local Python server, and adds them as objects (tiling, seam-stitching, TACS)."
    automaticModule = "io.github.uw.loci.extension.fibertracing"
}

allprojects {
    repositories {
        mavenLocal()
        mavenCentral()
        maven {
            name = "SciJava"
            url = uri("https://maven.scijava.org/content/repositories/releases")
        }
        maven {
            name = "OME-Artifacts"
            url = uri("https://artifacts.openmicroscopy.org/artifactory/maven/")
        }
    }
}

dependencies {
    // Provided by QuPath at runtime.
    shadow(libs.bundles.qupath)
    shadow(libs.bundles.logging)
    shadow(libs.qupath.fxtras)
    // gson (de)serialises the socket JSON. QuPath ships it, so it is not bundled:
    // the `shadow` configuration means "provided at runtime", not "packed into the jar".
    shadow(libs.gson)

    testImplementation(libs.bundles.qupath)
    testImplementation(libs.bundles.logging)
    testImplementation(libs.gson)
    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.13.4")
}

tasks.test {
    useJUnitPlatform()
}

// JavaFX, which QuPath provides, is only on the main compile classpath.
sourceSets.test {
    compileClasspath += configurations.compileClasspath.get()
    runtimeClasspath += configurations.compileClasspath.get()
}

// Only the -all.jar is installed or released. The plain jar held the same classes and,
// left over in build/libs, was easy to pick up stale by mistake.
tasks.named<Jar>("jar") {
    enabled = false
}

tasks.withType<JavaCompile> {
    // QuPath 0.7 runs on Java 21; pin bytecode target so any build JDK emits
    // loadable classes.
    options.release.set(21)
    options.compilerArgs.add("-Xlint:deprecation")
    options.compilerArgs.add("-Xlint:unchecked")
}

// QuPath 0.7.0's maven artifacts are published as requiring JVM 25 (org.gradle.jvm.version=25),
// even though the QuPath app runs on Java 21. options.release=21 makes Gradle resolve a
// JVM-21-compatible classpath, which then rejects those JVM-25 artifacts on a clean build. Force
// the resolvable classpaths to request JVM 25 so the deps resolve; bytecode target (21) is
// unaffected, so the jar still loads on Java 21. (Upstream QuPath metadata bug; remove if fixed.)
configurations.configureEach {
    if (isCanBeResolved) {
        attributes {
            attribute(org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 25)
        }
    }
}
