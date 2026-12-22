package com.santos.tareas

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.santos.tareas.databinding.ActivitySettingsBinding
import java.io.File

class SettingsActivity : AppCompatActivity() {

    companion object {
        private const val REQUEST_IMPORT_BACKUP = 300
    }

    private lateinit var binding: ActivitySettingsBinding
    private var pendingUpdate: UpdateManager.UpdateInfo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.backButton.setOnClickListener { finish() }

        binding.emptyTrashRow.setOnClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle(R.string.vaciar_papelera)
                .setMessage(R.string.confirmar_vaciar_papelera)
                .setPositiveButton(R.string.eliminar_definitivamente) { _, _ ->
                    NoteRepository.emptyTrash(this)
                    TaskRepository.emptyTrash(this)
                    Toast.makeText(this, R.string.papelera, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        binding.exportRow.setOnClickListener { exportBackup() }
        binding.importRow.setOnClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle(R.string.importar_backup)
                .setMessage(R.string.confirmar_importar_backup)
                .setPositiveButton(android.R.string.ok) { _, _ -> pickBackupFile() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        binding.checkUpdateRow.setOnClickListener { checkForUpdate() }
        binding.downloadUpdateButton.setOnClickListener {
            pendingUpdate?.let { downloadAndInstall(it) }
        }
    }

    private fun downloadAndInstall(info: UpdateManager.UpdateInfo) {
        binding.checkUpdateRow.isEnabled = false
        binding.downloadUpdateButton.isEnabled = false
        binding.downloadUpdateButton.text = getString(R.string.actualizacion_progreso, 0)

        Thread {
            val file = UpdateManager.downloadUpdate(applicationContext, info) { progress ->
                runOnUiThread {
                    binding.downloadUpdateButton.text =
                        getString(R.string.actualizacion_progreso, progress)
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.checkUpdateRow.isEnabled = true
                binding.downloadUpdateButton.isEnabled = true
                binding.downloadUpdateButton.text = getString(R.string.actualizacion_descargar)
                if (file != null) {
                    UpdateManager.installApk(this, file)
                } else {
                    Toast.makeText(this, R.string.actualizacion_error_descarga, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun checkForUpdate() {
        binding.downloadUpdateButton.visibility = android.view.View.GONE
        binding.checkUpdateText.text = getString(R.string.actualizacion_buscando)

        Thread {
            val result = UpdateManager.checkForUpdate(this)
            runOnUiThread {
                when (result) {
                    is UpdateManager.CheckResult.UpdateAvailable -> {
                        pendingUpdate = result.info
                        binding.checkUpdateText.text =
                            getString(R.string.actualizacion_disponible, result.info.tagName)
                        binding.downloadUpdateButton.visibility = android.view.View.VISIBLE
                    }
                    is UpdateManager.CheckResult.UpToDate -> {
                        pendingUpdate = null
                        binding.checkUpdateText.text = getString(R.string.actualizacion_al_dia)
                    }
                    is UpdateManager.CheckResult.Error -> {
                        pendingUpdate = null
                        binding.checkUpdateText.text = getString(R.string.buscar_actualizacion)
                        Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    private fun exportBackup() {
        Thread {
            val file = try {
                val dir = File(cacheDir, "backups").apply { mkdirs() }
                File(dir, "notas_backup.zip").also { BackupManager.exportZip(applicationContext, it) }
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (file == null) {
                    Toast.makeText(this, R.string.backup_error, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, getString(R.string.exportar_backup)))
                Toast.makeText(this, R.string.backup_exportado, Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun pickBackupFile() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" }
        startActivityForResult(intent, REQUEST_IMPORT_BACKUP)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_IMPORT_BACKUP || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        // Fuera del hilo principal: con fotos la copia puede pesar bastante.
        Thread {
            val ok = try {
                contentResolver.openInputStream(uri)
                    ?.use { BackupManager.importBackup(applicationContext, it) } == true
            } catch (e: Exception) {
                false
            }
            runOnUiThread {
                val message = if (ok) R.string.backup_importado else R.string.backup_error
                Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
            }
        }.start()
    }
}
