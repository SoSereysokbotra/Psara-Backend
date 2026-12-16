package dev.khmercraft.common.migration;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Turns a Mongo ObjectId into a UUIDv7 that is always the same for the same id (Q-64). Stores and users
 * are migrated by other services, so a product can only point at them if every service computes the
 * same UUID. Both ids start with a creation time; the other 8 bytes of the ObjectId and a 10-bit kind
 * fill the random part of the UUID, so nothing is lost and {@link #toObjectId} can reverse it.
 */
public final class LegacyIds {

    public static final int PRODUCT = 0;
    public static final int STORE = 1;
    public static final int USER = 2;
    public static final int WAREHOUSE = 3;
    public static final int STORE_CATEGORY = 4;
    public static final int STORE_SUBCATEGORY = 5;
    public static final int STORE_COLLECTION = 6;
    public static final int SELLER_APPLICATION = 7;
    private static final int FIRST_IMAGE = 256;
    private static final int FIRST_VARIANT = 512;
    private static final int MAX_CHILDREN = 256;

    private static final Pattern OBJECT_ID = Pattern.compile("^[0-9a-fA-F]{24}$");
    private static final long LOW_62_BITS = 0x3FFF_FFFF_FFFF_FFFFL;

    private LegacyIds() {
    }

    public static UUID toUuid(String objectId, int kind) {
        if (objectId == null || !OBJECT_ID.matcher(objectId).matches()) {
            throw new IllegalArgumentException("is not an ObjectId");
        }
        long millis = Long.parseLong(objectId.substring(0, 8), 16) * 1000;
        long tail = Long.parseUnsignedLong(objectId.substring(8), 16);
        long high = millis << 16 | 0x7000L | (long) kind << 2 | tail >>> 62;
        long low = 0x8000_0000_0000_0000L | tail & LOW_62_BITS;
        return new UUID(high, low);
    }

    public static UUID imageId(String productObjectId, int index) {
        return childId(productObjectId, FIRST_IMAGE, index);
    }

    public static UUID variantId(String productObjectId, int index) {
        return childId(productObjectId, FIRST_VARIANT, index);
    }

    public static String toObjectId(UUID id) {
        long seconds = (id.getMostSignificantBits() >>> 16) / 1000;
        long tail = (id.getMostSignificantBits() & 0b11) << 62 | id.getLeastSignificantBits() & LOW_62_BITS;
        return String.format("%08x%016x", seconds, tail);
    }

    private static UUID childId(String productObjectId, int firstKind, int index) {
        if (index >= MAX_CHILDREN) {
            throw new IllegalArgumentException("has more than " + MAX_CHILDREN + " images or variants");
        }
        return toUuid(productObjectId, firstKind + index);
    }
}
