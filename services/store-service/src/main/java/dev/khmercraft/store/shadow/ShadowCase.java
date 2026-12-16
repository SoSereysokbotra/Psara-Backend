package dev.khmercraft.store.shadow;

/**
 * One read sent to both systems. The paths differ only in ids, which are ObjectIds on one side and
 * UUIDs on the other.
 *
 * @param openStore whether the store in the path exists and finished onboarding
 */
record ShadowCase(Kind kind, String legacyPath, String storePath, boolean openStore) {

    enum Kind {
        SELLERS, DIRECTORY, STORE, CATEGORIES, COLLECTIONS, COLLECTION
    }

    static ShadowCase same(Kind kind, String path) {
        return new ShadowCase(kind, path, path, true);
    }
}
