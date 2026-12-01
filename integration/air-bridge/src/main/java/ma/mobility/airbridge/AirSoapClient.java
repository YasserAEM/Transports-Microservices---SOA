package ma.mobility.airbridge;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.time.Duration;
import java.util.List;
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
        return ((SearchFlightsResponse) template.marshalSendAndReceive(request)).getFlight();
    }

    String hold(String flightId, int seats) {
        HoldFlightRequest request = new HoldFlightRequest();
        request.setFlightId(flightId);
        request.setSeats(seats);
        try {
            return ((HoldFlightResponse) template.marshalSendAndReceive(request)).getHoldId();
        } catch (SoapFaultClientException fault) {
            throw classify(fault, "Plus assez de places sur ", "Vol inconnu : ");
        }
    }

    String confirm(String holdId) {
        ConfirmFlightRequest request = new ConfirmFlightRequest();
        request.setHoldId(holdId);
        try {
            return ((ConfirmFlightResponse) template.marshalSendAndReceive(request)).getBookingRef();
        } catch (SoapFaultClientException fault) {
            throw classify(fault, "Maintien inconnu ou expiré : ");
        }
    }

    void cancel(String reference) {
        CancelFlightRequest request = new CancelFlightRequest();
        request.setReference(reference);
        if (!(template.marshalSendAndReceive(request) instanceof CancelFlightResponse response)
                || response.getStatus() == null || response.getStatus().isBlank()) {
            throw new WebServiceIOException("Missing cancellation status");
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
