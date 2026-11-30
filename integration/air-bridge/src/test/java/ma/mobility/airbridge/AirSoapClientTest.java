package ma.mobility.airbridge;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.ws.soap.client.SoapFaultClientException;

class AirSoapClientTest {
    @Test
    void classifiesOnlyKnownFaultsForTheCalledOperation() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ws", exchange -> {
            try (exchange) {
                byte[] body = """
                    <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
                      <s:Body><s:Fault><faultcode>s:Server</faultcode>
                        <faultstring>Vol inconnu : missing</faultstring>
                      </s:Fault></s:Body>
                    </s:Envelope>
                    """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/xml");
                exchange.sendResponseHeaders(500, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            AirSoapClient client = new AirSoapClient("http://127.0.0.1:" + server.getAddress().getPort() + "/ws");
            assertThatThrownBy(() -> client.hold("missing", 1)).isInstanceOf(AirNotAvailableException.class);
            assertThatThrownBy(() -> client.confirm("missing")).isInstanceOf(SoapFaultClientException.class);
        } finally {
            server.stop(0);
        }
    }
}
