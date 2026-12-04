package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "analysis_runs")
data class AnalysisRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val analysisName: String,
    val createdAtEpochMs: Long,
    val status: String,
    val referenceVideoJson: String,
    val comparisonVideoJson: String,
    val referenceTimestampMs: Long,
    val analysisWidth: Int,
    val analysisHeight: Int,
    val settingsJson: String,
    val summaryJson: String,
    val artifactDirectoryPath: String,
    val errorMessage: String? = null
)

@Entity(
    tableName = "frame_results",
    foreignKeys = [
        ForeignKey(
            entity = AnalysisRunEntity::class,
            parentColumns = ["id"],
            childColumns = ["analysisId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("analysisId"), Index(value = ["analysisId", "frameIndex"], unique = true)]
)
data class FrameResultEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val analysisId: Long,
    val frameIndex: Int,
    val timestampMs: Long,
    val changedPixels: Int,
    val totalPixels: Int,
    val changedPercentage: Double,
    val averageDifference: Double,
    val maxDifference: Int,
    val detectedRegionCount: Int,
    val detectedRegionsJson: String,
    val alignmentResultJson: String?,
    val microMotionJson: String? = null,
    val hasSavedArtifacts: Boolean
)

@Entity(
    tableName = "export_records",
    foreignKeys = [
        ForeignKey(
            entity = AnalysisRunEntity::class,
            parentColumns = ["id"],
            childColumns = ["analysisId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("analysisId")]
)
data class ExportRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val analysisId: Long,
    val format: String,
    val fileName: String,
    val uriString: String,
    val exportedAtEpochMs: Long
)
