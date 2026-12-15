package com.example.webedge

/** Rotation and SmartGrip lab commands, separate from normal menu navigation. */
internal interface MenuDiagnostics {
    fun rotationRecording(): Boolean
    fun rotationSummary(): String
    fun rotationHasReport(): Boolean
    fun startRotationRecording(): Boolean
    fun stopRotationRecording()
    fun copyRotationReport()
    fun exportRotationReport()
    fun gripLiveReading(): String?
    fun gripStatus(): SmartGripController.Status
    fun gripFixedDock(): GripSide
    fun setGripCondition(condition: GripCondition)
    fun startGripRecording(new: Boolean): Boolean
    fun stopGripRecording()
    fun exportGripReport()
}
