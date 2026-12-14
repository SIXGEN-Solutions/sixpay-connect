$ProbeFile = Join-Path $env:TEMP "Kci05AdminLookupProbe.java"

@'
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.regex.Pattern;

class Kci05AdminLookupProbe {

    public static void main(String[] args) throws Exception {

        String baseUrl = "https://localhost:8543";
        String realm = "sixpay-m2m";
        String clientId = "sixpay-m2m-admin";

        char[] secret = System.console()
            .readPassword("Keycloak Admin Client Secret: ");

        try {
            var client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

            String form =
                "grant_type=client_credentials" +
                "&client_id=" + clientId +
                "&client_secret=" +
                URLEncoder.encode(
                    new String(secret),
                    StandardCharsets.UTF_8);

            var tokenRequest = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/realms/" + realm
                    + "/protocol/openid-connect/token"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type",
                    "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();

            var tokenResponse = client.send(
                tokenRequest,
                HttpResponse.BodyHandlers.ofString());

            System.out.println(
                "TOKEN HTTP STATUS: " + tokenResponse.statusCode());

            if (tokenResponse.statusCode() != 200) {
                System.exit(1);
            }

            var matcher = Pattern.compile(
                "\"access_token\"\\s*:\\s*\"([^\"]+)\"")
                .matcher(tokenResponse.body());

            if (!matcher.find()) {
                throw new IllegalStateException("Access token missing");
            }

            String token = matcher.group(1);

            var lookupRequest = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/admin/realms/" + realm
                    + "/clients?clientId=" + clientId + "&search=false"))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();

            var lookupResponse = client.send(
                lookupRequest,
                HttpResponse.BodyHandlers.ofString());

            System.out.println(
                "LOOKUP HTTP STATUS: " + lookupResponse.statusCode());

            if (lookupResponse.statusCode() != 200) {
                System.exit(2);
            }

            String body = lookupResponse.body();

            boolean expectedUuid = body.contains(
                "f38882c5-c4fd-488a-a517-ec19ce936b30");

            System.out.println(
                "EXPECTED CLIENT UUID PRESENT: " + expectedUuid);

            if (!expectedUuid) {
                System.exit(3);
            }

            System.out.println("KCI05 ADMIN LOOKUP CHECK: PASS");

        } finally {
            Arrays.fill(secret, '\0');
        }
    }
}
'@ | Set-Content -Path $ProbeFile -Encoding ascii

java "$ProbeFile"

Write-Host "KCI05 ADMIN LOOKUP EXIT CODE: $LASTEXITCODE"