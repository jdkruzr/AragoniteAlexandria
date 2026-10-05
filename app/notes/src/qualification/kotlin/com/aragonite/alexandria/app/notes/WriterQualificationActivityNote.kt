package com.aragonite.alexandria.app.notes

/** The production writer host driven by the isolated harness. */
class WriterQualificationActivityNote : NotebookActivityNote() {
    override fun onCreate(savedInstanceState:android.os.Bundle?) {
        check(packageName == "com.aragonite.alexandria.qualification")
        QualificationHarness.install()
        super.onCreate(savedInstanceState)
    }
    companion object { const val NOTEBOOK = NotebookActivityNote.NOTEBOOK; const val CREATION = NotebookActivityNote.CREATION }
}
