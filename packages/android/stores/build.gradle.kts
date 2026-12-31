plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core"))
    api(project(":chat"))
    api(project(":diff"))
    api(project(":domain"))
    implementation(project(":markdown"))
    testImplementation(testFixtures(project(":core")))
}
