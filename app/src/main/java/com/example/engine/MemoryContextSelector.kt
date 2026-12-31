package com.example.engine

import com.example.data.EngineeringMemory

object MemoryContextSelector {
    private val ignoredTerms = setOf(
        "about", "after", "also", "and", "are", "for", "from", "have", "into", "that",
        "the", "this", "with", "your", "use", "when", "where", "will"
    )

    fun select(memories: List<EngineeringMemory>, goal: String, maxEntries: Int = 16): List<EngineeringMemory> {
        if (maxEntries <= 0 || memories.isEmpty()) return emptyList()
        val terms = Regex("[a-z0-9_]{3,}")
            .findAll(goal.lowercase())
            .map { it.value }
            .filterNot { it in ignoredTerms }
            .toSet()
        fun relevance(memory: EngineeringMemory): Int {
            val title = memory.title.lowercase()
            val content = memory.content.lowercase()
            val relatedFiles = memory.relatedFiles.lowercase()
            return terms.sumOf { term ->
                when {
                    term in title -> 3
                    term in relatedFiles -> 2
                    term in content -> 1
                    else -> 0
                }
            }
        }
        val skills = memories.filter { it.category == "skill" }
            .sortedWith(compareByDescending<EngineeringMemory> { relevance(it) }
                .thenBy { it.title.lowercase() })
            .take((maxEntries / 2).coerceAtLeast(1))
        val remaining = memories.filterNot { it in skills }
        val relevant = remaining
            .filter { relevance(it) > 0 }
            .sortedWith(compareByDescending<EngineeringMemory> { relevance(it) }
                .thenByDescending { it.updatedAt?.toDate()?.time ?: 0L })
            .take(maxEntries - skills.size)
        val fallback = if (relevant.isEmpty()) {
            remaining.sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                .take(maxEntries - skills.size)
        } else {
            emptyList()
        }
        return (skills + relevant + fallback).take(maxEntries)
    }
}
