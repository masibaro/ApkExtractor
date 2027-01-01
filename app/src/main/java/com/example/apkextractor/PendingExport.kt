package com.example.apkextractor

internal fun <T> writePendingExport(write: () -> Unit, publish: () -> T, discard: () -> Unit): T =
    try {
        write()
        publish()
    } catch (failure: Exception) {
        try {
            discard()
        } catch (cleanup: Exception) {
            failure.addSuppressed(cleanup)
        }
        throw failure
    }
