package com.ultron.capture.ui

import com.ultron.capture.core.stats.InsightEntry
import com.ultron.capture.data.EntryUi

/** Real-data projection used by every chart and counter. */
fun EntryUi.toInsight() = InsightEntry(
    id = id, title = entry.title, category = categoryName, tags = tags, createdAt = entry.createdAt,
    isTask = openTasks > 0 || entry.primaryType == "TASK", isIdea = entry.primaryType == "IDEA" || categoryName == "Ideas",
    isProject = entry.projectName != null || categoryName == "Projects",
)
