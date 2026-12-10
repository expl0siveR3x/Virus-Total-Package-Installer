package com.vtinstaller.app

/**
 * Runs inside a process spawned by Shizuku with shell (uid 2000) rights.
 * It exists purely to execute one command and hand back its output, because
 * the public Shizuku API no longer exposes a direct "run this command" call.
 */
class UserService : IUserService.Stub() {

    override fun destroy() = System.exit(0)

    override fun exit() = System.exit(0)

    override fun exec(command: Array<String>): String {
        return try {
            val process = ProcessBuilder(*command)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val code = process.waitFor()
            "exit:$code\n$output"
        } catch (t: Throwable) {
            "exit:-1\n${t.message}"
        }
    }
}
