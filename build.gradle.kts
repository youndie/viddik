plugins {
    alias(wip.plugins.composeMultiplatform) apply false
    alias(wip.plugins.composeCompiler) apply false
    alias(wip.plugins.androidKotlinMultiplatformLibrary) apply false
    alias(wip.plugins.ksp) apply false
    alias(libs.plugins.dokka)
}


dependencies {
    dokka(projects.viddikAnnotations)
    dokka(projects.viddikProcessor)
    dokka(projects.viddikTestingCore)
    dokka(projects.viddikShowroom)
    dokka(projects.viddikGradlePlugin)
}

// What a JVM consumer resolves, for `:viddik-gradle-plugin:loopTest` to be one — into a directory of
// its own, given as `-Dmaven.repo.local=<absolute path>/build/loop-test-repository`. The Android and
// Apple publications are left out: nothing in that project asks for them.
tasks.register("publishForLoopTest") {
    description = "Publishes the JVM artifacts to the local Maven repository for the loop's own test."
    dependsOn(
        ":viddik-annotations:publishKotlinMultiplatformPublicationToMavenLocal",
        ":viddik-annotations:publishDesktopPublicationToMavenLocal",
        ":viddik-testing-core:publishKotlinMultiplatformPublicationToMavenLocal",
        ":viddik-testing-core:publishJvmPublicationToMavenLocal",
        ":viddik-processor:publishToMavenLocal",
        ":viddik-gradle-plugin:publishToMavenLocal",
    )
}
