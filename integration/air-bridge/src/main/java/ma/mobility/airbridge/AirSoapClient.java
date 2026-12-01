package ma.mobility.airbridge;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import ma.mobility.airbridge.soap.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.stereotype.Component;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;
import org.springframework.ws.transport.http.HttpUrlConnectionMessageSender;

@Component
class AirSoapClient {
    private static final Logger LOG = LoggerFactory.getLogger(AirSoapClient.class);
    private final WebServiceTemplate template;

    AirSoapClient(@Value("${air.soap.url}") String url) {
        Jaxb2Marshaller marshaller = new Jaxb2Marshaller();
        marshaller.setContextPath("ma.mobility.airbridge.soap");
        template = new WebServiceTemplate(marshaller);
        template.setDefaultUri(url);
        HttpUrlConnectionMessageSender sender = new HttpUrlConnectionMessageSender() {
            @Override
            protected void prepareConnection(HttpURLConnection connection) throws IOException {
                super.prepareConnection(connection);
                // Streaming prevents HttpURLConnection from resending a buffered POST on disconnect.
                connection.setChunkedStreamingMode(8192);
                connection.setInstanceFollowRedirects(false);
            }
        };
        sender.setConnectionTimeout(Duration.ofSeconds(3));
        sender.setReadTimeout(Duration.ofSeconds(5));
        template.setMessageSender(sender);
    }

    List<Flight> search(String origin, String destination, String date) {
        SearchFlightsRequest request = new SearchFlightsRequest();
        request.setOrigin(origin);
        request.setDestination(destination);
        request.setDate(date);
        return call("searchFlights", () ->
            ((SearchFlightsResponse) template.marshalSendAndReceive(request)).getFlight());
    }

    String hold(String flightId, int seats) {
        HoldFlightRequest request = new HoldFlightRequest();
        request.setFlightId(flightId);
        request.setSeats(seats);
        try {
            return call("holdFlight", () ->
                ((HoldFlightResponse) template.marshalSendAndReceive(request)).getHoldId());
        } catch (SoapFaultClientException fault) {
            throw classify(fault, "Plus assez de places sur ", "Vol inconnu : ");
        }
    }

    String confirm(String holdId) {
        ConfirmFlightRequest request = new ConfirmFlightRequest();
        request.setHoldId(holdId);
        try {
            return call("confirmFlight", () ->
                ((ConfirmFlightResponse) template.marshalSendAndReceive(request)).getBookingRef());
        } catch (SoapFaultClientException fault) {
            throw classify(fault, "Maintien inconnu ou expiré : ");
        }
    }

    void cancel(String reference) {
        CancelFlightRequest request = new CancelFlightRequest();
        request.setReference(reference);
        call("cancelFlight", () -> {
            if (!(template.marshalSendAndReceive(request) instanceof CancelFlightResponse response)
                    || response.getStatus() == null || response.getStatus().isBlank()) {
                throw new WebServiceIOException("Missing cancellation status");
            }
            return null;
        });
    }

    private static <T> T call(String operation, Supplier<T> remote) {
        Span span = GlobalOpenTelemetry.getTracer("ma.mobility.airbridge")
            .spanBuilder("soap." + operation)
            .setSpanKind(SpanKind.CLIENT)
            .setAttribute("peer.service", "air-partner-soap")
            .setAttribute("rpc.system", "soap")
            .setAttribute("rpc.method", operation)
            .startSpan();
        try (Scope ignored = span.makeCurrent()) {
            LOG.info("Appel SOAP {}", operation);
            return remote.get();
        } catch (RuntimeException failure) {
            // Partner fault text may contain caller data. Keep only the exception type.
            span.addEvent("exception", Attributes.of(AttributeKey.stringKey("exception.type"),
                failure.getClass().getName()));
            span.setStatus(StatusCode.ERROR);
            throw failure;
        } finally {
            span.end();
        }
    }

    private static RuntimeException classify(SoapFaultClientException fault, String... prefixes) {
        String reason = fault.getFaultStringOrReason();
        for (String prefix : prefixes) {
            if (reason != null && reason.startsWith(prefix)) {
                return new AirNotAvailableException(reason);
            }
        }
        return fault;
    }
}
