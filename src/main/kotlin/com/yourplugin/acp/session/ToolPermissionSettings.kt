package com.yourplugin.acp.session

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@State(name = "AcpToolPermissionSettings", storages = [Storage("acp-tool-permissions.xml")])
@Service(Service.Level.PROJECT)
class ToolPermissionSettings : SimplePersistentStateComponent<ToolPermissionSettings.PermissionSettingsState>(PermissionSettingsState()) {
    var rules: String?
        get() = state.rules
        set(value) {
            state.rules = value
        }

    class PermissionSettingsState : BaseState() {
        var rules by string()
    }
}
