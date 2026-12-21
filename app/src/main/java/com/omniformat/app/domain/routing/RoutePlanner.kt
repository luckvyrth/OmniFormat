package com.omniformat.app.domain.routing

import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import java.util.PriorityQueue

/**
 * Weighted directed-graph multi-hop route planner (inspired by Filee's RoutePlanner).
 * Combines 1-hop direct engine capabilities with curated low-loss intermediate hubs
 * (e.g. DOCX/ODT/RTF -> MARKDOWN -> EPUB, VCF/ICS -> CSV -> XLSX, OFD -> PDF -> WEBP/CBZ,
 * YAML/TOML/XML -> JSON -> XLSX) without duplicating any conversion engine code.
 */
object RoutePlanner {

    data class RouteStep(
        val from: FileFormat,
        val to: FileFormat,
        val cost: Int
    )

    private val HUB_COSTS: Map<FileFormat, Int> = mapOf(
        FileFormat.HTML to 14,
        FileFormat.MARKDOWN to 15,
        FileFormat.CSV to 13,
        FileFormat.JSON to 14,
        FileFormat.PDF to 20,
        FileFormat.PNG to 18
    )

    private val FORBIDDEN_INTERMEDIATE_CATEGORIES = setOf(
        MediaCategory.ARCHIVE
    )

    /**
     * Finds the lowest-cost format sequence `[source, ..., target]` with at most [maxHops] edges.
     * Returns empty list if no route exists.
     */
    fun findRoute(
        source: FileFormat,
        target: FileFormat,
        allowSameFormat: Boolean = false,
        maxHops: Int = 2
    ): List<FileFormat> {
        if (source == target && !allowSameFormat) return emptyList()

        val direct = FormatRouter.directTargetsFor(source, allowSameFormat)
        if (target in direct) {
            return listOf(source, target)
        }
        if (maxHops <= 1) return emptyList()

        data class Node(
            val format: FileFormat,
            val cost: Int,
            val path: List<FileFormat>
        ) : Comparable<Node> {
            override fun compareTo(other: Node): Int = cost.compareTo(other.cost)
        }

        val bestCost = mutableMapOf(source to 0)
        val queue = PriorityQueue<Node>()
        queue.add(Node(source, 0, listOf(source)))

        while (queue.isNotEmpty()) {
            val current = queue.poll() ?: break
            val hopsUsed = current.path.size - 1
            if (hopsUsed >= maxHops) continue

            val nextCandidates = FormatRouter.directTargetsFor(current.format, allowSameImageFormat = false)
            for (next in nextCandidates) {
                if (next in current.path) continue

                if (next == target) {
                    return current.path + next
                }

                // Only traverse curated low-loss intermediate hubs
                if (!isAllowedIntermediateHub(source, current.format, next, target)) continue

                val stepCost = HUB_COSTS[next] ?: continue
                val nextCost = current.cost + stepCost
                if (nextCost < (bestCost[next] ?: Int.MAX_VALUE)) {
                    bestCost[next] = nextCost
                    queue.add(Node(next, nextCost, current.path + next))
                }
            }
        }
        return emptyList()
    }

    /**
     * Returns all multi-hop targets reachable from [source] within [maxHops] that are NOT
     * already in [FormatRouter.directTargetsFor].
     */
    fun multiHopTargetsFor(source: FileFormat, maxHops: Int = 2): List<FileFormat> {
        val direct = FormatRouter.directTargetsFor(source, allowSameImageFormat = false).toSet()
        val discovered = linkedSetOf<FileFormat>()

        for (hub in direct) {
            if (hub !in HUB_COSTS) continue
            if (hub.category in FORBIDDEN_INTERMEDIATE_CATEGORIES) continue
            val secondHopTargets = FormatRouter.directTargetsFor(hub, allowSameImageFormat = false)
            for (candidate in secondHopTargets) {
                if (candidate == source || candidate in direct) continue
                if (isUsefulMultiHopPair(source, hub, candidate)) {
                    discovered += candidate
                }
            }
        }
        if (maxHops >= 3) {
            for (candidate in FileFormat.entries) {
                if (candidate == source || candidate in direct || candidate in discovered) continue
                if (findRoute(source, candidate, maxHops = maxHops).size >= 3) {
                    discovered += candidate
                }
            }
        }
        return discovered.toList()
    }

    private fun isAllowedIntermediateHub(
        origin: FileFormat,
        current: FileFormat,
        hub: FileFormat,
        finalTarget: FileFormat
    ): Boolean {
        if (hub !in HUB_COSTS) return false
        if (hub.category in FORBIDDEN_INTERMEDIATE_CATEGORIES) return false
        return isUsefulMultiHopPair(origin, hub, finalTarget)
    }

    private fun isUsefulMultiHopPair(
        source: FileFormat,
        hub: FileFormat,
        target: FileFormat
    ): Boolean {
        if (target.category == MediaCategory.ARCHIVE) return false
        return when (hub) {
            FileFormat.MARKDOWN -> source.category == MediaCategory.DOCUMENT &&
                (target == FileFormat.EPUB || target == FileFormat.DOCX)
            FileFormat.HTML -> source.category == MediaCategory.DOCUMENT &&
                (target == FileFormat.EPUB || target == FileFormat.DOCX)
            FileFormat.CSV -> (source == FileFormat.XLSX || source == FileFormat.ODS ||
                source == FileFormat.VCF || source == FileFormat.ICS) &&
                target.category in setOf(MediaCategory.DATA, MediaCategory.DOCUMENT)
            FileFormat.JSON -> source.category == MediaCategory.DATA &&
                target == FileFormat.XLSX
            FileFormat.PDF -> source.category == MediaCategory.DOCUMENT &&
                source != FileFormat.CBZ &&
                (target.category == MediaCategory.IMAGE || target == FileFormat.CBZ)
            FileFormat.PNG -> source.category == MediaCategory.IMAGE &&
                (target == FileFormat.GIF || target == FileFormat.APNG || target == FileFormat.MP4)
            else -> false
        }
    }
}
