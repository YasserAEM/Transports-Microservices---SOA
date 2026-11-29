package ma.mobility.canonical;

import java.util.List;

public interface MobilityProvider {

    List<Offer> search(
        String origin,
        String destination,
        String date
    );

    String hold(String offerId, int quantity);

    String confirm(String holdId);

    void cancel(String reference);
}
