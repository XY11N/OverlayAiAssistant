package com.example.overlayai.service

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.overlayai.util.Constants
import com.example.overlayai.util.PermissionHelper

class ScreenReaderService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Event dipantau secara pasif; node tree dibaca on-demand lewat rootInActiveWindow
    }

    override fun onInterrupt() {
        // Tidak ada state khusus yang perlu dihentikan
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    /**
     * Mengekstrak seluruh teks & contentDescription dari pohon node layar aktif.
     */
    fun getScreenContent(): String {
        val root = rootInActiveWindow ?: return ""
        val lines = LinkedHashSet<String>()
        val pkgName = root.packageName?.toString().orEmpty()
        if (pkgName.isNotBlank()) {
            lines.add("App: $pkgName")
        }

        collectNodeText(node = root, depth = 0, outLines = lines)

        val joined = lines.joinToString(separator = "\n")
        return PermissionHelper.sanitizeInput(joined, Constants.MAX_SCREEN_CONTENT_LENGTH)
    }

    private fun collectNodeText(
        node: AccessibilityNodeInfo?,
        depth: Int,
        outLines: MutableSet<String>
    ) {
        if (node == null || depth > 28) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()

        val tag = when {
            node.isEditable -> "[Input]"
            node.isClickable -> "[Tombol]"
            else -> ""
        }

        if (text.isNotEmpty() && desc.isNotEmpty() && !text.equals(desc, ignoreCase = true)) {
            outLines.add("$tag $text ($desc)".trim())
        } else if (text.isNotEmpty()) {
            outLines.add("$tag $text".trim())
        } else if (desc.isNotEmpty()) {
            outLines.add("$tag $desc".trim())
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            collectNodeText(child, depth + 1, outLines)
        }
    }

    /**
     * Mencari node berdasarkan text atau contentDescription (case-insensitive).
     */
    fun findNodeByText(text: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val query = text.trim()
        if (query.isEmpty()) return null

        // 1. Pencarian cepat bawaan AccessibilityNodeInfo
        val quickMatches = root.findAccessibilityNodeInfosByText(query)
        val exactQuick = quickMatches.firstOrNull { node ->
            node.text?.toString()?.equals(query, ignoreCase = true) == true ||
                node.contentDescription?.toString()?.equals(query, ignoreCase = true) == true
        }
        if (exactQuick != null) return exactQuick
        if (quickMatches.isNotEmpty()) return quickMatches.first()

        // 2. Pencarian rekursif pada contentDescription & substring
        return searchNodeRecursive(root, query.lowercase(), 0)
    }

    private fun searchNodeRecursive(
        node: AccessibilityNodeInfo?,
        lowerQuery: String,
        depth: Int
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 28) return null

        val nodeText = node.text?.toString()?.lowercase().orEmpty()
        val nodeDesc = node.contentDescription?.toString()?.lowercase().orEmpty()

        if (nodeText.contains(lowerQuery) || nodeDesc.contains(lowerQuery)) {
            return node
        }

        for (i in 0 until node.childCount) {
            val found = searchNodeRecursive(node.getChild(i), lowerQuery, depth + 1)
            if (found != null) return found
        }
        return null
    }

    /**
     * Mengklik node target; jika node bukan clickable, naik ke parent terdekat yang clickable.
     */
    fun clickNodeByText(text: String): Boolean {
        val target = findNodeByText(text) ?: return false
        var current: AccessibilityNodeInfo? = target
        var hops = 0
        while (current != null && hops < 6) {
            if (current.isClickable && current.isEnabled) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            hops++
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /**
     * Mengisi teks ke kolom input yang sesuai hint/label, kolom yang sedang fokus,
     * atau kolom editable pertama yang ditemukan di layar.
     */
    fun setTextToField(targetHintOrText: String?, inputText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val editableNodes = mutableListOf<AccessibilityNodeInfo>()
        collectEditableNodes(root, 0, editableNodes)

        if (editableNodes.isEmpty()) return false

        val targetNode = if (!targetHintOrText.isNullOrBlank()) {
            val query = targetHintOrText.trim().lowercase()
            editableNodes.firstOrNull { node ->
                val hint = node.hintText?.toString()?.lowercase().orEmpty()
                val text = node.text?.toString()?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                hint.contains(query) || text.contains(query) || desc.contains(query)
            } ?: editableNodes.firstOrNull { it.isFocused } ?: editableNodes.first()
        } else {
            editableNodes.firstOrNull { it.isFocused } ?: editableNodes.first()
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                inputText
            )
        }
        return targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun collectEditableNodes(
        node: AccessibilityNodeInfo?,
        depth: Int,
        outList: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null || depth > 28) return
        val className = node.className?.toString().orEmpty()
        if (node.isEditable || className.contains("EditText", ignoreCase = true)) {
            outList.add(node)
        }
        for (i in 0 until node.childCount) {
            collectEditableNodes(node.getChild(i), depth + 1, outList)
        }
    }

    /**
     * Menggulir kontainer scrollable ke depan ("down") atau ke belakang ("up").
     */
    fun scrollScreen(direction: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val scrollable = findScrollableNode(root, 0) ?: return false
        val action = if (direction.equals("up", ignoreCase = true)) {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        return scrollable.performAction(action)
    }

    private fun findScrollableNode(
        node: AccessibilityNodeInfo?,
        depth: Int
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 28) return null
        if (node.isScrollable) return node

        for (i in 0 until node.childCount) {
            val found = findScrollableNode(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile
        var instance: ScreenReaderService? = null
            private set
    }
}
