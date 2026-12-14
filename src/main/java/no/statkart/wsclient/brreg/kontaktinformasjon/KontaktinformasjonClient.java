package no.statkart.wsclient.brreg.kontaktinformasjon;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import com.google.common.io.CharStreams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Klasse for å gjøre kall mot enhetsregisteret sitt api for kontaktinformasjon for seksjonssameier. Alle seksjonssameier
 * med ni eller flere seksjoner er påkrevd registrert i foretaksregisteret, mens det er friviligg for mindre sameier.
 * <p>
 * En veldig enkel implementasjon som benytter seg av URL-er og parser returstrengen for hånd.
 * <p>
 * Format på response er som følger:
 * <p>
 * [
 * {
 * "orgnr": "000000000",
 * "kommnr": "3411",
 * "gaardsnr": "527",
 * "bruksnr": "1",
 * "festenr": null,
 * "matrikkelenhetid": "31874161",
 * "rekkefolge": "1"
 * },
 * {
 * "orgnr": "000000000",
 * "kommnr": "3411",
 * "gaardsnr": "527",
 * "bruksnr": "1",
 * "festenr": null,
 * "matrikkelenhetid": "31874161",
 * "rekkefolge": "1"
 * }
 * ]
 * <p>
 * OBS! Respons fra tjenesten er ikke pretty-printet slik, den er uten linjeskift.
 * <p>
 * Se <a href="https://data.brreg.no/enhetsregisteret/api/docs/index.html">https://data.brreg.no/enhetsregisteret/api/docs/index.html</a> for dokumentasjon av Brønnøysunds tjenester.
 */
public class KontaktinformasjonClient {
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
    private static final String KARTVERKET_ORGNR = "971040238";
    private static final int HTTP_OK = 200;
    private static final int HTTP_NOT_FOUND = 404;
    private static final int HTTP_BAD_REQUEST = 400;
    Logger logger = LoggerFactory.getLogger(KontaktinformasjonClient.class);

    private final JsonMapper objectMapper = JsonMapper.builder()
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final String endpointURL;

    /**
     * Konstruktør for klienten. Hvis parameteren er null vil vi gå mot testsystem for Brønnøysunds tjenester
     */
    public KontaktinformasjonClient(String endpointURL) {
        var baseEndpoint = endpointURL != null ? endpointURL : "https://data.brreg.no:443/enhetsregisteret/api/matrikkelenhet";
        this.endpointURL = baseEndpoint + "?matrikkelenhetid=";
    }

    /**
     * Tjeneste for å kalle på Brønnøysunds enhetsregister-tjenester for å hente ut kontaktinformasjon for et
     * seksjonssameie. Input til kallet er den matrikkelens id for den seksjonerte matrikkelenheten.
     * <p>
     * Se <a href="https://data.brreg.no/enhetsregisteret/api/docs/index.html">https://data.brreg.no/enhetsregisteret/api/docs/index.html</a> for dokumentasjon av Brønnøysunds tjenester.
     *
     * @param matrikkelenhetId Matrikkelenhet vi vil søke etter
     * @return Liste av organisasjonsnummer som er kontaktinformasjon for angitt matrikkelenhet. Tom liste hvis ingenting
     * er registrert
     */
    public List<String> findKontaktinformasjonForMatrikkelenhetId(Long matrikkelenhetId) {
        try {
            var request = HttpRequest.newBuilder()
                .uri(URI.create(this.endpointURL + matrikkelenhetId))
                .timeout(READ_TIMEOUT)
                .build();

            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());

            // APIet svarer med 404 dersom ressursen man etterspør ikke finnes. For at det ikke skal feile svarer vi med tom liste.
            if (response.statusCode() == HTTP_NOT_FOUND) {
                logger.info("404 mot BRREG ved oppslag på kontaktinformasjon for matrikkelenhet id {}", matrikkelenhetId);
                return Collections.emptyList();
            } else if (response.statusCode() >= HTTP_BAD_REQUEST) {
                var error = CharStreams.toString(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
                logger.error("{} mot BRREG for matrikkelenhet id {}; {}", response.statusCode(), matrikkelenhetId, error);
                throw new RuntimeException(error);
            }

            List<OrgNr> orgNrs = objectMapper.readValue(response.body(), new TypeReference<>() {});
            return orgNrs.stream()
                .map(it -> it.orgnr)
                .sorted()
                .collect(Collectors.toList());

        } catch (InterruptedException | IOException | tools.jackson.core.JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Sjekker at BRREG sitt enhetsregister svarer ved å slå opp Kartverket. Kaster aldri exception.
     *
     * @return true hvis oppslaget gir 200, ellers false
     */
    public boolean isHealthy() {
        var healthCheckURI = URI.create(this.endpointURL).resolve("enheter/" + KARTVERKET_ORGNR);
        try {
            var request = HttpRequest.newBuilder().uri(healthCheckURI).timeout(READ_TIMEOUT).build();
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() == HTTP_OK) {
                return true;
            }
            logger.error("Helsesjekk mot BRREG feilet med status {} for {}", response.statusCode(), healthCheckURI);
        } catch (Exception e) {
            logger.error("Helsesjekk mot BRREG feilet for {}", healthCheckURI, e);
        }
        return false;
    }

    private static class OrgNr {
        public String orgnr;
    }
}
