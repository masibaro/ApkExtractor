package com.example.apkextractor

data class AppItem(
    val label: String,
    val packageName: String,
    val version: String,
    val apkPaths: List<String>, // base + split APKs
    val isSystem: Boolean,
    val sizeBytes: Long,
    val installTime: Long,
    val updateTime: Long,
)

enum class SortOrder { NAME, SIZE, INSTALLED, UPDATED }
