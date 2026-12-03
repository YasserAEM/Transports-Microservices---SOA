package ma.mobility.booking;

import ma.mobility.canonical.TransportMode;

/** Une ligne du dossier : le mode, le hold posé chez le fournisseur et, une fois confirmée, la référence. */
public record DossierLineRequest(TransportMode mode, String holdId, String bookingRef) {}
