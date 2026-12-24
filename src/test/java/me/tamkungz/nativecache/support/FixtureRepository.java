package me.tamkungz.nativecache.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class FixtureRepository {
    public static final String BODY = "hello jar";
    public static final String JAR = "/repo/demo/lib/1.0/lib-1.0.jar";
    public static final String POM = "/repo/demo/lib/1.0/lib-1.0.pom";
    public static final String MODULE = "/repo/demo/lib/1.0/lib-1.0.module";

    private FixtureRepository() {
    }

    public static HttpServer start(Map<String, AtomicInteger> served) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            served.computeIfAbsent(path, key -> new AtomicInteger()).incrementAndGet();
            if (path.startsWith("/private/")) {
                if (!"Basic dXNlcjpwdw==".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    exchange.close();
                    return;
                }
                path = "/repo/" + path.substring("/private/".length());
            }
            byte[] body;
            if (path.equals("/a.jar") || path.equals(JAR)) {
                body = BODY.getBytes(StandardCharsets.UTF_8);
            } else if (path.equals(POM)) {
                body = pom("lib").getBytes(StandardCharsets.UTF_8);
            } else if (path.equals("/repo/demo/forbidden/1.0/forbidden-1.0.pom")) {
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
                return;
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return server;
    }

    private static String pom(String artifact) {
        return "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion>"
                + "<groupId>demo</groupId><artifactId>" + artifact + "</artifactId><version>1.0</version>"
                + "</project>";
    }
}
