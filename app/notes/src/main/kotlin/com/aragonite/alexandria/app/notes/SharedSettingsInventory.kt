package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.app.notes.SharedSettingsView.Section as S

/** Executable migration checklist. Legacy controls are accounted for without binding
 * their notebook-only services to a mixed-library owner. IDs support a parity test. */
internal object SharedSettingsInventory {
    class Item(val section:SharedSettingsView.Section,val title:Int,val detail:Int,vararg val legacyIds:Int)
    val items=listOf(
        Item(S.ABOUT,R.string.settings_plan_licenses_title,R.string.settings_plan_licenses),
    )
    val retiredLegacyIds=setOf(R.id.check_viwoods_native_preview)
    val connectedLegacyIds=setOf(R.id.check_sync_on_close,R.id.container_recognition_models,R.id.btn_download_recognition_model,
        R.id.input_caldav_url,R.id.input_caldav_username,R.id.input_caldav_password,R.id.btn_caldav_save,R.id.btn_caldav_test,
        R.id.container_caldav_queued,R.id.btn_caldav_drain_now,R.id.input_bin_retention_days,R.id.check_debug_logs,
        R.id.rb_start_last,R.id.rb_start_library,R.id.rb_transcription_off,R.id.rb_transcription_openai,R.id.rb_transcription_anthropic,R.id.input_transcription_base_url,R.id.input_transcription_model,R.id.input_transcription_api_key,R.id.btn_transcription_save,R.id.btn_transcription_test,R.id.btn_backup_library,R.id.btn_restore_library,R.id.btn_notebook_defaults,R.id.text_app_version,R.id.check_sync_enabled,
        R.id.input_sync_url,R.id.input_sync_username,R.id.input_sync_password,R.id.btn_sync_save,R.id.input_sync_interval)
}
