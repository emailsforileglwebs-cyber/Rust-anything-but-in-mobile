package com.example.engine.converter

import com.example.data.model.DiffLine
import com.example.data.model.DiffLineType

/** Pure-Kotlin Myers/LCS line diff generator for side-by-side / unified file comparison. */
object DiffEngine {

  fun computeDiff(originalText: String, generatedText: String): List<DiffLine> {
    val oldLines = originalText.lines().take(300)
    val newLines = generatedText.lines().take(300)
    val n = oldLines.size
    val m = newLines.size

    val dp = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) {
      for (j in m - 1 downTo 0) {
        dp[i][j] =
          if (oldLines[i] == newLines[j]) dp[i + 1][j + 1] + 1
          else maxOf(dp[i + 1][j], dp[i][j + 1])
      }
    }

    val result = mutableListOf<DiffLine>()
    var i = 0
    var j = 0
    while (i < n && j < m) {
      when {
        oldLines[i] == newLines[j] -> {
          result.add(DiffLine(DiffLineType.UNCHANGED, i + 1, j + 1, oldLines[i]))
          i++
          j++
        }
        dp[i + 1][j] >= dp[i][j + 1] -> {
          result.add(DiffLine(DiffLineType.REMOVED, i + 1, null, oldLines[i]))
          i++
        }
        else -> {
          result.add(DiffLine(DiffLineType.ADDED, null, j + 1, newLines[j]))
          j++
        }
      }
    }
    while (i < n) {
      result.add(DiffLine(DiffLineType.REMOVED, i + 1, null, oldLines[i]))
      i++
    }
    while (j < m) {
      result.add(DiffLine(DiffLineType.ADDED, null, j + 1, newLines[j]))
      j++
    }
    return result
  }
}
