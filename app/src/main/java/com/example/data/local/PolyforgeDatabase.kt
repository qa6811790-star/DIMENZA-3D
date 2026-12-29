package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "scan_projects")
data class ScanProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val mode: String,               // SINGLE_PHOTO | MULTI_PHOTO
    val createdAt: Long,
    val meshFilePath: String,
    val texturePngPath: String?,
    val thumbnailPath: String?,
    val vertexCount: Int,
    val edgeCount: Int,
    val triangleCount: Int,
    val photographedTriangles: Int,
    val inferredTriangles: Int,
    val qualityScore: Float,
    val engineLabel: String,
    val warningsSummary: String,
    val photoCount: Int,
    val coveragePercent: Float,
    val lastExportPath: String?,
    val lastExportFormat: String?,
)

@Entity(tableName = "reconstruction_jobs")
data class ReconstructionJobEntity(
    @PrimaryKey val id: String,
    val projectName: String,
    val mode: String,
    val status: String,             // QUEUED | RUNNING | COMPLETED | CANCELLED | FAILED
    val stageLabel: String,
    val progress: Float,            // 0..1
    val inputCount: Int,
    val qualityProfile: String,
    val createdAt: Long,
    val completedAt: Long?,
    val projectId: String?,
    val errorMessage: String?,
    val warningsLog: String,
)

@Entity(tableName = "local_models")
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val name: String,
    val task: String,               // Depth | Segmentation | Photogrammetry
    val runtime: String,            // Built-in | ONNX Runtime | TensorFlow Lite
    val version: String,
    val expectedSizeMb: Float,
    val isBuiltIn: Boolean,
    val isInstalled: Boolean,
    val localFilePath: String?,
    val sha256Checksum: String?,
    val hardwareNote: String,
    val description: String,
    val updatedAt: Long,
)

@Dao
interface PolyforgeDao {
    @Query("SELECT * FROM scan_projects ORDER BY createdAt DESC")
    fun observeProjects(): Flow<List<ScanProjectEntity>>

    @Query("SELECT * FROM scan_projects WHERE id = :id LIMIT 1")
    suspend fun getProjectById(id: String): ScanProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(project: ScanProjectEntity)

    @Query("DELETE FROM scan_projects WHERE id = :id")
    suspend fun deleteProjectById(id: String)

    @Query("DELETE FROM scan_projects")
    suspend fun clearAllProjects()

    @Query("SELECT * FROM reconstruction_jobs ORDER BY createdAt DESC")
    fun observeJobs(): Flow<List<ReconstructionJobEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJob(job: ReconstructionJobEntity)

    @Query("DELETE FROM reconstruction_jobs WHERE id = :id")
    suspend fun deleteJobById(id: String)

    @Query("DELETE FROM reconstruction_jobs WHERE status IN ('COMPLETED', 'CANCELLED', 'FAILED')")
    suspend fun clearFinishedJobs()

    @Query("SELECT * FROM local_models ORDER BY isBuiltIn DESC, name ASC")
    fun observeModels(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models WHERE id = :id LIMIT 1")
    suspend fun getModelById(id: String): LocalModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: LocalModelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertModelsIgnore(models: List<LocalModelEntity>)
}

@Database(
    entities = [
        ScanProjectEntity::class,
        ReconstructionJobEntity::class,
        LocalModelEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class PolyforgeDatabase : RoomDatabase() {
    abstract fun dao(): PolyforgeDao

    companion object {
        @Volatile
        private var INSTANCE: PolyforgeDatabase? = null

        fun getInstance(context: Context): PolyforgeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PolyforgeDatabase::class.java,
                    "polyforge_scanner.db",
                ).build().also { INSTANCE = it }
            }
        }
    }
}
