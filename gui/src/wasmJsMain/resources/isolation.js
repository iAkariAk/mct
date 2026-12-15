// Static hosts may not provide the isolation headers needed by SharedArrayBuffer.
async function prepareIsolation() {
    if (crossOriginIsolated || !navigator.serviceWorker) return
    const registration = await navigator.serviceWorker.register('./isolation-worker.js')
    if (navigator.serviceWorker.controller?.scriptURL === new URL('isolation-worker.js', registration.scope).href) return
    await navigator.serviceWorker.ready
    const key = 'mct:reload:' + registration.scope
    if (sessionStorage.getItem(key)) return
    sessionStorage.setItem(key, '1')
    location.reload()
    return true
}

prepareIsolation().catch(console.error).then(reloading => {
    if (reloading) return
    if (crossOriginIsolated) {
        try { sessionStorage.removeItem('mct:reload:' + new URL('./', location.href).href) } catch {}
    }
    const script = document.createElement('script')
    script.src = './gui.js'
    document.body.append(script)
})
