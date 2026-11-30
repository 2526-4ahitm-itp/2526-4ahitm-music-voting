package at.htl.domain;

/**
 * The music source a party is bound to for its whole lifetime (party spec "Single Provider per Party").
 * {@link #LOCAL} plays files from a folder on the TV laptop (change add-local-folder-provider).
 */
public enum ProviderKind {
    SPOTIFY,
    YOUTUBE,
    LOCAL
}
