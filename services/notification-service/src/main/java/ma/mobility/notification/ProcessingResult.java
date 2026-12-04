package ma.mobility.notification;

/** SENT : notification créée. DUPLICATE : événement déjà traité, rien n'a été fait. IGNORED : événement sans notification. */
public enum ProcessingResult {
    SENT,
    DUPLICATE,
    IGNORED
}
