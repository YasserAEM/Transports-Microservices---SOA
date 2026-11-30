package ma.mobility.railbridge;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import mobility.rail.RailBooking;
import mobility.rail.RailBookingHelper;
import org.omg.CORBA.INV_OBJREF;
import org.omg.CORBA.ORB;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class RailCorbaClient {
    private final Path iorFile;
    private final ORB orb;

    RailCorbaClient(@Value("${rail.corba.ior-file}") Path iorFile) {
        this.iorFile = iorFile;
        Properties properties = new Properties();
        properties.setProperty("org.omg.CORBA.ORBClass", "org.jacorb.orb.ORB");
        properties.setProperty("org.omg.CORBA.ORBSingletonClass", "org.jacorb.orb.ORBSingleton");
        properties.setProperty("jacorb.connection.client.connect_timeout", "3000");
        properties.setProperty("jacorb.connection.client.pending_reply_timeout", "5000");
        properties.setProperty("jacorb.retries", "0");
        orb = ORB.init(new String[0], properties);
    }

    RailBooking booking() {
        try {
            String ior = Files.readString(iorFile).strip();
            if (!ior.startsWith("IOR:")) {
                throw new INV_OBJREF("Invalid rail IOR file");
            }
            RailBooking booking = RailBookingHelper.narrow(orb.string_to_object(ior));
            if (booking == null) {
                throw new INV_OBJREF("Missing rail object reference");
            }
            return booking;
        } catch (IOException exception) {
            throw new RailUnavailableException(exception);
        }
    }

    @PreDestroy
    void close() {
        orb.destroy();
    }
}
