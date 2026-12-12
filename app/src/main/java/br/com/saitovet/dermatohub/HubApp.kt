package br.com.saitovet.dermatohub

import android.app.Application
import androidx.room.Room
import br.com.saitovet.dermatohub.data.AudioFiles
import br.com.saitovet.dermatohub.data.HubDatabase
import br.com.saitovet.dermatohub.transcription.ScribGateway
import br.com.saitovet.dermatohub.workflow.HubWorkflow

class HubApp : Application() {
    val hub by lazy {
        val database = Room.databaseBuilder(this, HubDatabase::class.java, "dermatohub.db").build()
        HubWorkflow(this, database, AudioFiles(this), ScribGateway(this))
    }
}
