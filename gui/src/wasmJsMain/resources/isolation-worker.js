// Only modify this application's own documents and dedicated worker scripts.
self.addEventListener('fetch', event => {
    const request = event.request
    if (request.method !== 'GET' || !request.url.startsWith(self.registration.scope)) return
    if (request.destination !== 'document' && request.destination !== 'worker') return
    event.respondWith(fetch(request).then(response => {
        if (!response.ok || response.type !== 'basic' || !response.url.startsWith(self.registration.scope)) return response
        const headers = new Headers(response.headers)
        headers.set('Cross-Origin-Opener-Policy', 'same-origin')
        headers.set('Cross-Origin-Embedder-Policy', 'require-corp')
        return new Response(response.body, {
            status: response.status,
            statusText: response.statusText,
            headers
        })
    }))
})
