$ProbeFile = Join-Path $env:TEMP "Kci05TlsProbe.java"

@'
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;

class Kci05TlsProbe {

    public static void main(String[] args) throws Exception {

        System.setProperty("javax.net.ssl.trustStore", args[0]);
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");

        char[] password = System.console()
                .readPassword("Truststore password: ");

        System.setProperty(
                "javax.net.ssl.trustStorePassword",
                new String(password));

        Arrays.fill(password, '\0');

        var client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        for (String path : new String[] {
                "/.well-known/openid-configuration",
                "/protocol/openid-connect/certs"
        }) {

            var request = HttpRequest.newBuilder()
                    .uri(URI.create(args[1] + path))
                    .timeout(Duration.ofSeconds(30))
                    .GET()
                    .build();

            var response = client.send(
                    request,
                    HttpResponse.BodyHandlers.discarding());

            System.out.println(
                    path + " : HTTP " + response.statusCode());

            if (response.statusCode() != 200) {
                System.exit(1);
            }
        }

        System.out.println("KCI05 JAVA TLS CHECK: PASS");
    }
}
'@ | Set-Content -Path $ProbeFile -Encoding ascii

java "$ProbeFile" "$SixpayTruststore" "$GIssuer"

$JavaTlsExit = $LASTEXITCODE

Write-Host "KCI05 JAVA TLS EXIT CODE: $JavaTlsExit"