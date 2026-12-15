package mct.worker

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import web.location.location
import web.url.URLSearchParams

@OptIn(ExperimentalWasmJsInterop::class)
fun main() {
    when (val role = URLSearchParams(location.search).get("role".toJsString())?.toString()) {
        "compute" -> serveCompute(CoroutineScope(SupervisorJob() + Dispatchers.Default))
        // Resume browser I/O directly on the dedicated worker without a dispatch per promise.
        "fs" -> serveFiles(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        null -> send("fatal", message = "缺少 Worker 参数 role")
        else -> send("fatal", message = "未知 Worker 角色: $role")
    }
}
