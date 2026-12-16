package dev.khmercraft.catalog.shadow;

/**
 * One read sent to both systems. Only a store filter differs between the two paths, because the store
 * id is an ObjectId on one side and a UUID on the other.
 */
record ShadowCase(Kind kind, String legacyPath, String catalogPath) {

    enum Kind {
        LIST, DETAIL, IMAGE, CATEGORIES
    }

    static ShadowCase same(Kind kind, String path) {
        return new ShadowCase(kind, path, path);
    }
}
