if (config.devServer) {
    config.devServer.host = "127.0.0.1";
    config.devServer.headers = {
        ...config.devServer.headers,
        "Cross-Origin-Opener-Policy": "same-origin",
        "Cross-Origin-Embedder-Policy": "require-corp",
    };
    config.devServer.open = false;
}
