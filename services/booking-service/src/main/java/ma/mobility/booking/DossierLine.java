package ma.mobility.booking;

import ma.mobility.canonical.TransportMode;

public record DossierLine(TransportMode mode, String holdId, String bookingRef) {}
