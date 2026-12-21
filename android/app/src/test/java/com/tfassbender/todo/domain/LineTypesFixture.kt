package com.tfassbender.todo.domain

import kotlinx.serialization.json.Json
import java.io.File

/** The server's line-types.json (path set by app/build.gradle.kts), so the app is tested against the same rules. */
object LineTypesFixture {
    val lineTypes: LineTypes by lazy {
        val path = System.getProperty("todo.lineTypesFile") ?: error("todo.lineTypesFile is not set - run the tests with Gradle")
        Json { ignoreUnknownKeys = true }.decodeFromString(File(path).readText())
    }
}
