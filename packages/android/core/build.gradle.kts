plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
}

dependencies {
    api(libs.coroutines.core)
    api(libs.serialization.json)
    api(libs.okhttp)
    implementation(libs.zxing.core)
    testImplementation(libs.coroutines.test)
    testFixturesApi(libs.okhttp.mockwebserver)
}
