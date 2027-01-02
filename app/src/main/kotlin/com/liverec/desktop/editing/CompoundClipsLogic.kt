package com.liverec.desktop.editing

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

const val DEFAULT_COMPOUND_COLOR_HEX: String = "#38BDF8"
private const val DEFAULT_COMPOUND_NAME: String = "复合片段"
private const val MAX_COMPOUND_NAME_LEN: Int = 40

/**
 * 复合片段（Compound Clip）：将主视频轨上连续的一组切片打包为逻辑分组，
 * 支持折叠为单块整体移动/拆分、展开进行内部精修与无损解包。
 */
data class ClipCompoundClip(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val segmentIds: List<String>,
    val collapsed: Boolean = true,
    val colorHex: String = DEFAULT_COMPOUND_COLOR_HEX,
)

/**
 * 打包复合片段的结果。
 *
 * 当选中的主轨切片不连续时，会先按原顺序聚拢到首个选中切片位置，并经
 * [remapConnectedClipsForProject] 同步迁移所有关联轨道，确保画面与叠层零漂移。
 */
data class PackCompoundResult(
    val project: ClipProject,
    val segments: List<ClipSegment>,
    val compounds: List<ClipCompoundClip>,
    val created: ClipCompoundClip?,
)

private fun sanitizeCompoundName(raw: String?): String {
    val cleaned = raw.orEmpty()
        .replace(Regex("[\\r\\n\\t]+"), " ")
        .replace(Regex(" {2,}"), " ")
        .trim()
        .take(MAX_COMPOUND_NAME_LEN)
    return cleaned.ifEmpty { DEFAULT_COMPOUND_NAME }
}

private fun sanitizeCompoundColorHex(raw: String?): String {
    val cleaned = raw?.trim()?.removePrefix("#").orEmpty()
    return if (cleaned.length == 6 && cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        "#${cleaned.uppercase(Locale.ROOT)}"
    } else {
        DEFAULT_COMPOUND_COLOR_HEX
    }
}

fun encodeCompoundClips(list: List<ClipCompoundClip>): JSONArray {
    val arr = JSONArray()
    for (item in list) {
        val ids = item.segmentIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (ids.isEmpty()) continue
        val idArr = JSONArray()
        for (sid in ids) idArr.put(sid)
        arr.put(
            JSONObject()
                .put("id", item.id.ifBlank { UUID.randomUUID().toString() })
                .put("name", sanitizeCompoundName(item.name))
                .put("segmentIds", idArr)
                .put("collapsed", item.collapsed)
                .put("colorHex", sanitizeCompoundColorHex(item.colorHex)),
        )
    }
    return arr
}

fun decodeCompoundClips(array: JSONArray?): List<ClipCompoundClip> {
    if (array == null || array.length() == 0) return emptyList()
    val result = ArrayList<ClipCompoundClip>(array.length())
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val idArr = obj.optJSONArray("segmentIds") ?: continue
        val segIds = ArrayList<String>(idArr.length())
        val seen = HashSet<String>(idArr.length())
        for (j in 0 until idArr.length()) {
            val sid = idArr.optString(j, "").trim()
            if (sid.isNotEmpty() && seen.add(sid)) {
                segIds += sid
            }
        }
        if (segIds.isEmpty()) continue
        result += ClipCompoundClip(
            id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() },
            name = sanitizeCompoundName(obj.optString("name", "")),
            segmentIds = segIds,
            collapsed = obj.optBoolean("collapsed", true),
            colorHex = sanitizeCompoundColorHex(obj.optString("colorHex", null)),
        )
    }
    return result
}

/**
 * 复合片段纯函数逻辑层：不持有 UI 状态，所有打包、解包、拆分与重组均可在 JVM 独立验证。
 */
object CompoundClipsLogic {

    /**
     * 归一化复合片段列表：
     * - 剔除不存在于 [segments] 的 `segmentId`；
     * - 成员去重并按在 [segments] 中的真实顺序排列；
     * - 保证每个复合片段的成员在 [segments] 中连续且至少包含 1 段，空复合或不连续脏数据自动清理；
     * - 避免不同复合片段重叠归属同一主片段（先到先得）。
     */
    fun sanitize(
        compounds: List<ClipCompoundClip>,
        segments: List<ClipSegment>,
    ): List<ClipCompoundClip> {
        if (compounds.isEmpty() || segments.isEmpty()) return emptyList()
        val indexById = HashMap<String, Int>(segments.size * 2)
        for ((idx, seg) in segments.withIndex()) {
            if (seg.id.isNotBlank() && !indexById.containsKey(seg.id)) {
                indexById[seg.id] = idx
            }
        }
        val claimedSegmentIds = HashSet<String>()
        val usedCompoundIds = HashSet<String>()
        val out = ArrayList<ClipCompoundClip>(compounds.size)

        for (raw in compounds) {
            val memberIndices = raw.segmentIds
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it in indexById && it !in claimedSegmentIds }
                .distinct()
                .map { indexById.getValue(it) }
                .sorted()
                .toList()
            if (memberIndices.isEmpty()) continue
            val isContiguous = memberIndices.last() - memberIndices.first() + 1 == memberIndices.size
            if (!isContiguous) continue

            val orderedIds = memberIndices.map { segments[it].id }
            claimedSegmentIds.addAll(orderedIds)
            var cid = raw.id.trim().ifEmpty { UUID.randomUUID().toString() }
            if (!usedCompoundIds.add(cid)) {
                cid = UUID.randomUUID().toString()
                usedCompoundIds.add(cid)
            }
            out += ClipCompoundClip(
                id = cid,
                name = sanitizeCompoundName(raw.name),
                segmentIds = orderedIds,
                collapsed = raw.collapsed,
                colorHex = sanitizeCompoundColorHex(raw.colorHex),
            )
        }
        return out.sortedBy { indexById[it.segmentIds.first()] ?: Int.MAX_VALUE }
    }

    /**
     * 将 [selectedIds] 对应的主片段打包为一个新的复合片段。
     *
     * 若选中段在主轨上不连续，先将选中段按原有先后顺序聚拢至首个选中段所在位置，
     * 并通过 [remapConnectedClipsForProject]（[MainEditKind.MOVE]）同步重映射所有关联轨；
     * 若选中的片段原本归属其他复合片段，会自动将其从旧复合中移出并对拆散的旧复合做连续性整理。
     */
    fun pack(
        project: ClipProject,
        existingCompounds: List<ClipCompoundClip>,
        selectedIds: Set<String>,
        name: String? = null,
    ): PackCompoundResult {
        val currentSegments = project.segments
        val cleanSelected = selectedIds.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (currentSegments.isEmpty() || cleanSelected.isEmpty()) {
            return PackCompoundResult(
                project = project,
                segments = currentSegments,
                compounds = sanitize(existingCompounds, currentSegments),
                created = null,
            )
        }
        val selectedIndices = currentSegments.indices.filter { currentSegments[it].id in cleanSelected }
        if (selectedIndices.isEmpty()) {
            return PackCompoundResult(
                project = project,
                segments = currentSegments,
                compounds = sanitize(existingCompounds, currentSegments),
                created = null,
            )
        }

        val firstIdx = selectedIndices.first()
        val isAlreadyContiguous = selectedIndices.last() - firstIdx + 1 == selectedIndices.size
        val selectedSegments = selectedIndices.map { currentSegments[it] }
        val packedIds = selectedSegments.map { it.id }
        val packedIdSet = packedIds.toHashSet()

        val nextSegments = if (isAlreadyContiguous) {
            currentSegments
        } else {
            val out = ArrayList<ClipSegment>(currentSegments.size)
            for (i in 0 until firstIdx) {
                out += currentSegments[i]
            }
            out.addAll(selectedSegments)
            for (i in firstIdx until currentSegments.size) {
                val seg = currentSegments[i]
                if (seg.id !in packedIdSet) {
                    out += seg
                }
            }
            out
        }

        val nextProject = if (isAlreadyContiguous) {
            project
        } else {
            remapConnectedClipsForProject(project, nextSegments, MainEditKind.MOVE)
        }

        val strippedExisting = existingCompounds.mapNotNull { comp ->
            val remaining = comp.segmentIds.filter { it !in packedIdSet }
            if (remaining.isEmpty()) null else comp.copy(segmentIds = remaining)
        }
        val reconciledExisting = splitBrokenCompoundsByContiguity(strippedExisting, nextSegments)
        val resolvedName = if (!name.isNullOrBlank()) {
            sanitizeCompoundName(name)
        } else {
            nextAutoCompoundName(reconciledExisting)
        }
        val created = ClipCompoundClip(
            id = UUID.randomUUID().toString(),
            name = resolvedName,
            segmentIds = packedIds,
            collapsed = true,
            colorHex = DEFAULT_COMPOUND_COLOR_HEX,
        )
        val finalCompounds = sanitize(reconciledExisting + created, nextSegments)
        val finalCreated = finalCompounds.firstOrNull { it.id == created.id } ?: created
        return PackCompoundResult(
            project = nextProject,
            segments = nextSegments,
            compounds = finalCompounds,
            created = finalCreated,
        )
    }

    /** 解除指定复合片段分组（无损保留主轨上的所有切片与顺序）。 */
    fun unpack(compounds: List<ClipCompoundClip>, compoundId: String): List<ClipCompoundClip> =
        compounds.filterNot { it.id == compoundId }

    /**
     * 主轨切片列表发生任意变更（拆分、删除、重排、段中插入）后自动对账复合片段：
     * - 拆分时把 `oldId` 替换为新生成的相邻 `[leftId, rightId]`；
     * - 删除时移除被删 ID，成员全删则自动丢弃复合；
     * - 移动或段中插入导致同一复合内成员不再连续时，按连续区间自动拆分为合法子复合并经 [sanitize] 兜底。
     */
    fun reconcileAfterSegmentsChanged(
        oldSegments: List<ClipSegment>,
        newSegments: List<ClipSegment>,
        compounds: List<ClipCompoundClip>,
    ): List<ClipCompoundClip> {
        if (compounds.isEmpty() || newSegments.isEmpty()) return emptyList()
        val splits = detectSegmentSplits(oldSegments, newSegments)
        val newIds = newSegments.mapTo(HashSet(newSegments.size * 2)) { it.id }

        val remapped = compounds.mapNotNull { comp ->
            val expanded = ArrayList<String>(comp.segmentIds.size + 1)
            for (sid in comp.segmentIds) {
                val splitPair = splits[sid]
                if (splitPair != null) {
                    if (splitPair.first in newIds) expanded += splitPair.first
                    if (splitPair.second in newIds && splitPair.second != splitPair.first) {
                        expanded += splitPair.second
                    }
                } else if (sid in newIds) {
                    expanded += sid
                }
            }
            if (expanded.isEmpty()) null else comp.copy(segmentIds = expanded.distinct())
        }

        val splitByContiguity = splitBrokenCompoundsByContiguity(remapped, newSegments)
        return sanitize(splitByContiguity, newSegments)
    }

    /**
     * 显式响应某段切片被一分为二（`oldSegmentId -> [leftSegmentId, rightSegmentId]`）：
     * - 若所属复合处于折叠态且 [splitCollapsedCompound] 为 `true`，从切口处将该复合一分为二成左右两个复合片段；
     * - 若处于展开态或 [splitCollapsedCompound] 为 `false`，留在同一复合内把 `oldSegmentId` 替换为 `[leftSegmentId, rightSegmentId]`。
     */
    fun splitCompoundAtSegmentSplit(
        compounds: List<ClipCompoundClip>,
        oldSegmentId: String,
        leftSegmentId: String,
        rightSegmentId: String,
        splitCollapsedCompound: Boolean,
    ): List<ClipCompoundClip> {
        if (oldSegmentId.isBlank() || leftSegmentId.isBlank() || rightSegmentId.isBlank()) {
            return compounds
        }
        val out = ArrayList<ClipCompoundClip>(compounds.size + 1)
        for (comp in compounds) {
            val idx = comp.segmentIds.indexOf(oldSegmentId)
            if (idx < 0) {
                out += comp
                continue
            }
            if (comp.collapsed && splitCollapsedCompound) {
                val leftIds = comp.segmentIds.take(idx) + leftSegmentId
                val rightIds = listOf(rightSegmentId) + comp.segmentIds.drop(idx + 1)
                out += comp.copy(segmentIds = leftIds.distinct())
                out += ClipCompoundClip(
                    id = UUID.randomUUID().toString(),
                    name = numberedSplitName(comp.name, 2),
                    segmentIds = rightIds.distinct(),
                    collapsed = true,
                    colorHex = comp.colorHex,
                )
            } else {
                val replaced = ArrayList<String>(comp.segmentIds.size + 1)
                for (i in comp.segmentIds.indices) {
                    if (i == idx) {
                        replaced += leftSegmentId
                        if (rightSegmentId != leftSegmentId) replaced += rightSegmentId
                    } else {
                        replaced += comp.segmentIds[i]
                    }
                }
                out += comp.copy(segmentIds = replaced.distinct())
            }
        }
        return out
    }

    fun setCollapsed(
        compounds: List<ClipCompoundClip>,
        compoundId: String,
        collapsed: Boolean,
    ): List<ClipCompoundClip> = compounds.map {
        if (it.id == compoundId) it.copy(collapsed = collapsed) else it
    }

    fun rename(
        compounds: List<ClipCompoundClip>,
        compoundId: String,
        name: String,
    ): List<ClipCompoundClip> {
        val trimmed = name.replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex(" {2,}"), " ").trim()
        if (trimmed.isEmpty()) return compounds
        val safeName = trimmed.take(MAX_COMPOUND_NAME_LEN)
        return compounds.map {
            if (it.id == compoundId) it.copy(name = safeName) else it
        }
    }

    fun findBySegmentId(
        compounds: List<ClipCompoundClip>,
        segmentId: String,
    ): ClipCompoundClip? {
        if (segmentId.isBlank()) return null
        return compounds.firstOrNull { segmentId in it.segmentIds }
    }

    /** 返回复合片段成员在 [segments] 中的连续下标范围；成员缺失或不连续时返回 `null`。 */
    fun memberIndexRange(
        compound: ClipCompoundClip,
        segments: List<ClipSegment>,
    ): IntRange? {
        if (compound.segmentIds.isEmpty() || segments.isEmpty()) return null
        val indexById = HashMap<String, Int>(segments.size * 2)
        for ((idx, seg) in segments.withIndex()) {
            if (!indexById.containsKey(seg.id)) indexById[seg.id] = idx
        }
        val uniqueIds = compound.segmentIds.distinct()
        val indices = ArrayList<Int>(uniqueIds.size)
        for (sid in uniqueIds) {
            val idx = indexById[sid] ?: return null
            indices += idx
        }
        indices.sort()
        val first = indices.first()
        val last = indices.last()
        if (last - first + 1 != indices.size) return null
        return first..last
    }

    private fun nextAutoCompoundName(existing: List<ClipCompoundClip>): String {
        val usedNames = existing.mapTo(HashSet()) { it.name }
        var n = 1
        while (true) {
            val candidate = "$DEFAULT_COMPOUND_NAME $n"
            if (candidate !in usedNames) return candidate
            n++
        }
    }

    private fun numberedSplitName(baseName: String, partNumber: Int): String {
        val suffix = " ($partNumber)"
        val base = sanitizeCompoundName(baseName)
        val trimmedBase = base.take((MAX_COMPOUND_NAME_LEN - suffix.length).coerceAtLeast(1)).trimEnd()
        return "$trimmedBase$suffix"
    }

    private fun splitBrokenCompoundsByContiguity(
        compounds: List<ClipCompoundClip>,
        segments: List<ClipSegment>,
    ): List<ClipCompoundClip> {
        if (compounds.isEmpty() || segments.isEmpty()) return emptyList()
        val indexById = HashMap<String, Int>(segments.size * 2)
        for ((idx, seg) in segments.withIndex()) {
            if (!indexById.containsKey(seg.id)) indexById[seg.id] = idx
        }
        val result = ArrayList<ClipCompoundClip>(compounds.size)
        for (comp in compounds) {
            val sortedIndices = comp.segmentIds
                .asSequence()
                .mapNotNull { indexById[it] }
                .distinct()
                .sorted()
                .toList()
            if (sortedIndices.isEmpty()) continue

            val runs = ArrayList<List<String>>()
            var currentRun = ArrayList<String>()
            var prevIdx = sortedIndices.first()
            currentRun += segments[prevIdx].id
            for (k in 1 until sortedIndices.size) {
                val idx = sortedIndices[k]
                if (idx == prevIdx + 1) {
                    currentRun += segments[idx].id
                } else {
                    runs += currentRun
                    currentRun = ArrayList()
                    currentRun += segments[idx].id
                }
                prevIdx = idx
            }
            runs += currentRun

            for ((runIndex, runIds) in runs.withIndex()) {
                if (runIndex == 0) {
                    result += comp.copy(segmentIds = runIds)
                } else {
                    result += ClipCompoundClip(
                        id = UUID.randomUUID().toString(),
                        name = numberedSplitName(comp.name, runIndex + 1),
                        segmentIds = runIds,
                        collapsed = comp.collapsed,
                        colorHex = comp.colorHex,
                    )
                }
            }
        }
        return result
    }

    /**
     * 推断旧列表到新列表中的切片拆分映射 `{oldId -> (leftId, rightId)}`。
     * 兼容「双新 UUID 拆分」、「段中插入致一分为二」及「左段复用原 ID + 右段新 ID」。
     */
    private fun detectSegmentSplits(
        oldSegments: List<ClipSegment>,
        newSegments: List<ClipSegment>,
    ): Map<String, Pair<String, String>> {
        if (oldSegments.isEmpty() || newSegments.size <= oldSegments.size) return emptyMap()
        val result = HashMap<String, Pair<String, String>>()

        // 情况 A：单段拆分（size + 1）或段中插入（size + 2）
        val delta = newSegments.size - oldSegments.size
        if (delta == 1 || delta == 2) {
            var prefix = 0
            while (prefix < oldSegments.size && oldSegments[prefix].id == newSegments[prefix].id) prefix++
            var suffix = 0
            while (
                suffix < oldSegments.size - prefix &&
                oldSegments[oldSegments.size - 1 - suffix].id == newSegments[newSegments.size - 1 - suffix].id
            ) suffix++
            if (prefix + suffix == oldSegments.size - 1) {
                val oldTarget = oldSegments[prefix]
                val left = newSegments[prefix]
                val right = newSegments[prefix + delta]
                if (left.source == oldTarget.source && right.source == oldTarget.source) {
                    result[oldTarget.id] = left.id to right.id
                    return result
                }
            }
        }

        // 情况 B：左段沿用原 ID 且时长变短，紧邻右段为新 ID 且同源
        val oldById = oldSegments.associateBy { it.id }
        for (i in 0 until newSegments.size - 1) {
            val left = newSegments[i]
            val right = newSegments[i + 1]
            val oldLeft = oldById[left.id] ?: continue
            if (right.id !in oldById &&
                left.source == oldLeft.source &&
                right.source == oldLeft.source &&
                left.durationMillis < oldLeft.durationMillis
            ) {
                result[oldLeft.id] = left.id to right.id
            }
        }
        return result
    }
}
