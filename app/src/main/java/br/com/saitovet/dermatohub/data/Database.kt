package br.com.saitovet.dermatohub.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class Stage(val title: String) {
    READY("Pronto"), RECORDING("Gravando"), WAITING("Aguardando"),
    TRANSCRIBING("Transcrevendo"), COMPLETE("Concluído"), FAILED("Falhou"),
    CANCELLED("Cancelado"), INTERRUPTED("Interrompido")
}

@Entity
data class Consultation(
    @PrimaryKey val id: String, val patient: String, val kind: String, val createdAt: Long,
    val fileName: String, val mime: String?, val durationMs: Long?, val stage: Stage,
    val error: String? = null
)

@Entity(
    foreignKeys = [ForeignKey(entity = Consultation::class, parentColumns = ["id"],
        childColumns = ["consultationId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("consultationId")]
)
data class TranscriptionRun(
    @PrimaryKey val id: String, val consultationId: String, val createdAt: Long,
    val provider: String, val providerIdentity: String, val stage: Stage, val startedAt: Long? = null,
    val finishedAt: Long? = null, val engine: String? = null, val engineVersion: String? = null,
    val raw: String? = null, val partial: String? = null, val edited: String? = null, val error: String? = null,
    val contractVersion: Int? = null, val processingMs: Long? = null, val modelReady: Boolean? = null
)

@Entity(
    primaryKeys = ["runId", "position"],
    foreignKeys = [ForeignKey(entity = TranscriptionRun::class, parentColumns = ["id"],
        childColumns = ["runId"], onDelete = ForeignKey.CASCADE)]
)
data class TranscriptSegment(val runId: String, val position: Int, val startMs: Long, val endMs: Long, val text: String)

@Dao
interface Store {
    @Query("SELECT * FROM Consultation ORDER BY createdAt DESC")
    fun consultations(): Flow<List<Consultation>>
    @Query("SELECT * FROM TranscriptionRun ORDER BY createdAt DESC")
    fun runs(): Flow<List<TranscriptionRun>>
    @Query("SELECT * FROM TranscriptSegment ORDER BY position")
    fun segments(): Flow<List<TranscriptSegment>>
    @Query("SELECT * FROM Consultation WHERE id = :id")
    suspend fun consultation(id: String): Consultation?
    @Query("SELECT * FROM TranscriptionRun WHERE stage = 'WAITING' ORDER BY createdAt LIMIT 1")
    suspend fun next(): TranscriptionRun?
    @Query("SELECT EXISTS(SELECT 1 FROM TranscriptionRun WHERE id = :id AND stage = 'WAITING')")
    suspend fun waiting(id: String): Boolean
    @Insert suspend fun add(consultation: Consultation)
    @Insert suspend fun add(run: TranscriptionRun)
    @Insert suspend fun add(segment: TranscriptSegment)
    @Update suspend fun update(consultation: Consultation)
    @Update suspend fun update(run: TranscriptionRun)
    @Query("SELECT raw FROM TranscriptionRun WHERE id = :id AND stage = 'COMPLETE'")
    suspend fun raw(id: String): String?
    @Query("UPDATE TranscriptionRun SET edited = :text WHERE id = :id AND stage = 'COMPLETE'")
    suspend fun edit(id: String, text: String)
    @Query("UPDATE Consultation SET stage = 'INTERRUPTED' WHERE stage IN ('RECORDING', 'TRANSCRIBING', 'WAITING')")
    suspend fun recoverConsultations()
    @Query("UPDATE TranscriptionRun SET stage = 'INTERRUPTED', finishedAt = :now WHERE stage IN ('TRANSCRIBING', 'WAITING')")
    suspend fun recoverRuns(now: Long)
    @Query("DELETE FROM Consultation WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(entities = [Consultation::class, TranscriptionRun::class, TranscriptSegment::class], version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)])
abstract class HubDatabase : RoomDatabase() { abstract fun store(): Store }
