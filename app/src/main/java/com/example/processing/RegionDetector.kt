package com.example.processing

import com.example.domain.model.ChangedRegion

/**
 * Iterative scanline/BFS connected-component detector for changed regions.
 * Uses preallocated primitive arrays to avoid GC churn and stack overflows on large frames.
 */
class RegionDetector(width: Int, height: Int) {
    private val total = width * height
    private val visited = ByteArray(total)
    private val queue = IntArray(total)

    fun detectRegions(
        binaryMask: ByteArray,
        width: Int,
        height: Int,
        minRegionSizePixels: Int,
        sensitivity: Float,
        timestampMs: Long
    ): List<ChangedRegion> {
        require(binaryMask.size == width * height)
        if (width * height != total) {
            return RegionDetector(width, height).detectRegions(
                binaryMask, width, height, minRegionSizePixels, sensitivity, timestampMs
            )
        }

        visited.fill(0)
        val regions = mutableListOf<ChangedRegion>()
        // Sensitivity controls neighborhood radius and effective min region tolerance:
        // High sensitivity (>=0.7): 8-connectivity and slight minSize relaxation (down to 70%)
        // Medium (0.3..0.7): 8-connectivity with exact minRegionSizePixels
        // Low (<0.3): 4-connectivity with stricter minRegionSizePixels (up to 130%)
        val use8Connected = sensitivity >= 0.3f
        val effectiveMinSize = when {
            sensitivity >= 0.75f -> (minRegionSizePixels * 0.7f).toInt().coerceAtLeast(1)
            sensitivity <= 0.25f -> (minRegionSizePixels * 1.3f).toInt().coerceAtLeast(minRegionSizePixels)
            else -> minRegionSizePixels.coerceAtLeast(1)
        }

        var nextId = 1
        for (startIdx in 0 until total) {
            if (binaryMask[startIdx].toInt() == 0 || visited[startIdx].toInt() != 0) continue

            var head = 0
            var tail = 0
            queue[tail++] = startIdx
            visited[startIdx] = 1

            var minX = startIdx % width
            var maxX = minX
            var minY = startIdx / width
            var maxY = minY
            var count = 0

            while (head < tail) {
                val idx = queue[head++]
                count++
                val x = idx % width
                val y = idx / width

                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                // 4-connected neighbors
                if (x > 0) {
                    val left = idx - 1
                    if (binaryMask[left].toInt() != 0 && visited[left].toInt() == 0) {
                        visited[left] = 1
                        queue[tail++] = left
                    }
                }
                if (x + 1 < width) {
                    val right = idx + 1
                    if (binaryMask[right].toInt() != 0 && visited[right].toInt() == 0) {
                        visited[right] = 1
                        queue[tail++] = right
                    }
                }
                if (y > 0) {
                    val up = idx - width
                    if (binaryMask[up].toInt() != 0 && visited[up].toInt() == 0) {
                        visited[up] = 1
                        queue[tail++] = up
                    }
                }
                if (y + 1 < height) {
                    val down = idx + width
                    if (binaryMask[down].toInt() != 0 && visited[down].toInt() == 0) {
                        visited[down] = 1
                        queue[tail++] = down
                    }
                }

                if (use8Connected) {
                    if (x > 0 && y > 0) {
                        val ul = idx - width - 1
                        if (binaryMask[ul].toInt() != 0 && visited[ul].toInt() == 0) {
                            visited[ul] = 1
                            queue[tail++] = ul
                        }
                    }
                    if (x + 1 < width && y > 0) {
                        val ur = idx - width + 1
                        if (binaryMask[ur].toInt() != 0 && visited[ur].toInt() == 0) {
                            visited[ur] = 1
                            queue[tail++] = ur
                        }
                    }
                    if (x > 0 && y + 1 < height) {
                        val dl = idx + width - 1
                        if (binaryMask[dl].toInt() != 0 && visited[dl].toInt() == 0) {
                            visited[dl] = 1
                            queue[tail++] = dl
                        }
                    }
                    if (x + 1 < width && y + 1 < height) {
                        val dr = idx + width + 1
                        if (binaryMask[dr].toInt() != 0 && visited[dr].toInt() == 0) {
                            visited[dr] = 1
                            queue[tail++] = dr
                        }
                    }
                }
            }

            if (count >= effectiveMinSize) {
                regions.add(
                    ChangedRegion(
                        id = nextId++,
                        minX = minX,
                        minY = minY,
                        maxX = maxX,
                        maxY = maxY,
                        pixelCount = count,
                        firstDetectedTimestampMs = timestampMs
                    )
                )
            }
        }

        return regions.sortedByDescending { it.pixelCount }
    }
}
