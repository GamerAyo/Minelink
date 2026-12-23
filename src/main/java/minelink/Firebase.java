package minelink;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;

/** Small REST client. Used only to swap connection details; video and input never pass through it. */
final class Firebase {
    private static final String KEY = "AIzaSyAg5pijno4AFgYmGvwLqWJLpcqpVXw4J64";
    private static final String DB = "https://minelink-fe712-default-rtdb.firebaseio.com/";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private String token, refresh;
    private long expires;
    String uid;

    private String send(String method, String url, String type, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
            .header("Content-Type", type)
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() >= 300) throw new IllegalStateException("Firebase error " + res.statusCode() + ": " + res.body());
        return res.body();
    }

    private synchronized String token() throws Exception {
        if (token != null && System.currentTimeMillis() < expires) return token;
        if (refresh == null) {
            JsonObject o = JsonParser.parseString(send("POST", "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + KEY,
                "application/json", "{\"returnSecureToken\":true}")).getAsJsonObject();
            token = o.get("idToken").getAsString();
            refresh = o.get("refreshToken").getAsString();
            uid = o.get("localId").getAsString();
        } else {
            JsonObject o = JsonParser.parseString(send("POST", "https://securetoken.googleapis.com/v1/token?key=" + KEY,
                "application/x-www-form-urlencoded", "grant_type=refresh_token&refresh_token=" + refresh)).getAsJsonObject();
            token = o.get("id_token").getAsString();
            refresh = o.get("refresh_token").getAsString();
        }
        expires = System.currentTimeMillis() + 50 * 60 * 1000;
        return token;
    }

    String signIn() throws Exception { token(); return uid; }

    private String url(String path) throws Exception { return DB + path + ".json?auth=" + token(); }

    JsonElement get(String path) throws Exception { return JsonParser.parseString(send("GET", url(path), "application/json", null)); }
    void put(String path, JsonElement v) throws Exception { send("PUT", url(path), "application/json", v.toString()); }
    void delete(String path) throws Exception { send("DELETE", url(path), "application/json", null); }
}
