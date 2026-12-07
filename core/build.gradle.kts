plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.serialization.json)
    implementation(libs.re2j)
    testImplementation(libs.junit)
    testImplementation(libs.serialization.json)
    testImplementation(libs.sqlite.jdbc)
}
