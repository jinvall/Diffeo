package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AnalysisDao {
    @Query("SELECT * FROM analysis_runs ORDER BY createdAtEpochMs DESC")
    fun observeAllRuns(): Flow<List<AnalysisRunEntity>>

    @Query("SELECT * FROM analysis_runs WHERE id = :analysisId")
    fun observeRunById(analysisId: Long): Flow<AnalysisRunEntity?>

    @Query("SELECT * FROM analysis_runs WHERE id = :analysisId")
    suspend fun getRunById(analysisId: Long): AnalysisRunEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRun(run: AnalysisRunEntity): Long

    @Query("UPDATE analysis_runs SET status = :status, summaryJson = :summaryJson, errorMessage = :errorMessage WHERE id = :analysisId")
    suspend fun updateRunStatusAndSummary(
        analysisId: Long,
        status: String,
        summaryJson: String,
        errorMessage: String?
    )

    @Query("UPDATE analysis_runs SET status = :status, errorMessage = :errorMessage WHERE id = :analysisId")
    suspend fun updateRunStatus(analysisId: Long, status: String, errorMessage: String?)

    @Query("DELETE FROM analysis_runs WHERE id = :analysisId")
    suspend fun deleteRunById(analysisId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFrameResults(frames: List<FrameResultEntity>)

    @Query("SELECT * FROM frame_results WHERE analysisId = :analysisId ORDER BY frameIndex ASC")
    fun observeFramesForRun(analysisId: Long): Flow<List<FrameResultEntity>>

    @Query("SELECT * FROM frame_results WHERE analysisId = :analysisId ORDER BY frameIndex ASC")
    suspend fun getFramesForRun(analysisId: Long): List<FrameResultEntity>

    @Query("SELECT COUNT(*) FROM frame_results WHERE analysisId = :analysisId")
    suspend fun getFrameCountForRun(analysisId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExportRecord(record: ExportRecordEntity): Long

    @Query("SELECT * FROM export_records WHERE analysisId = :analysisId ORDER BY exportedAtEpochMs DESC")
    fun observeExportsForRun(analysisId: Long): Flow<List<ExportRecordEntity>>

    @Query("SELECT * FROM export_records WHERE analysisId = :analysisId ORDER BY exportedAtEpochMs DESC")
    suspend fun getExportsForRun(analysisId: Long): List<ExportRecordEntity>
}
