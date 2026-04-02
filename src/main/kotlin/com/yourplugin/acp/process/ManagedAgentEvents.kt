package com.yourplugin.acp.process

import com.intellij.util.messages.Topic

interface ManagedAgentListener {
    fun adaptersChanged()
}

object ManagedAgentEvents {
    @JvmField
    val TOPIC: Topic<ManagedAgentListener> = Topic.create(
        "ACP managed adapter changes",
        ManagedAgentListener::class.java
    )
}
