package dev.inkpatch

import android.app.Instrumentation
import android.os.Bundle
import kotlinx.coroutines.runBlocking

// Device test uses only in-memory fixtures. Run with am instrument -w.
class EngineSmoke : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        start()
    }

    override fun onStart() {
        startActivitySync(
            android.content
                .Intent(targetContext, Main::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        val status = Bundle()
        val ok = runCatching {
            runBlocking {
                val engine = Compiler(targetContext)
                for ((path, code, target) in
                    listOf(
                        Triple("lib.ts", "export function pick() { return 1 }\npick()", "lib.ts"),
                        Triple("app.js", "import { pick } from './lib';\npick()", "lib.ts"),
                        Triple(
                            "demo.c",
                            "int pick(void) { return 1; }\nint a(void) { return pick(); }",
                            "demo.c",
                        ),
                        Triple(
                            "app.cpp",
                            "#include <lib.hpp>\nint a() { return pick(); }",
                            "include/lib.hpp",
                        ),
                    )) {
                    sendStatus(1, Bundle().apply { putString("file", path) })
                    val started = System.currentTimeMillis()
                    val offset = code.lines()[1].indexOf("pick")
                    val point = Position("test", "abc", path, 2, offset)
                    val rows =
                        engine.index(path, code, if (path == target) null else point) {
                            when (it) {
                                "lib.ts" -> "export function pick() { return 1 }"
                                "compile_commands.json" ->
                                    """[{"file":"app.cpp","directory":"/build","arguments":["clang++","-Iinclude"]}]"""
                                "include/lib.hpp" -> "inline int pick() { return 1; }"
                                else -> error("missing")
                            }
                        }
                    check(
                        resolvePoint(point, code.lines()[1], "pick", rows).any {
                            it.path == target && it.line == 1
                        }
                    ) {
                        "$path: $rows"
                    }
                    status.putLong(path, System.currentTimeMillis() - started)
                }
            }
        }
        ok.exceptionOrNull()?.let {
            status.putString("failure", it.stackTraceToString().take(1200))
        }
        finish(if (ok.isSuccess) -1 else 0, status)
    }
}
