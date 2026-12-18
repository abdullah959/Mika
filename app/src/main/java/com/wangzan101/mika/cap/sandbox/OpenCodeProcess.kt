package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.core.cap.sandbox.SandboxProcess

/** Long-lived OpenCode process handle returned by [AndroidSandbox.openOpenCode]. */
interface OpenCodeProcess : SandboxProcess {
    /** SIGKILL the launcher/process tree; returns the exit code if observed within the wait window. */
    fun killForcibly(): Int?
}
