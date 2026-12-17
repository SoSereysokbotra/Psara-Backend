package dev.khmercraft.store.shadow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.migration.LegacyIds;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The comparison must find a real difference and let through only the named ones. */
class ShadowComparatorTest {

    private static final String ID = "65a1b2c34000000000000001";
    private static final String OTHER_ID = "65a1b2c34000000000000002";
    private static final UUID PRODUCT = LegacyIds.toUuid(ID, LegacyIds.PRODUCT);

    private final ObjectMapper json = new ObjectMapper();
    private final ShadowComparator comparator = new ShadowComparator(Set.of(PRODUCT));

    private ShadowComparator.Result compare(ShadowCase.Kind kind, boolean openStore, String legacy, String actual) {
        return comparator.compare(new ShadowCase(kind, "/legacy", "/store", openStore), answer(legacy), answer(actual));
    }

    /** {@code status body}, with single quotes in the JSON. */
    private ShadowComparator.Answer answer(String text) {
        try {
            return new ShadowComparator.Answer(Integer.parseInt(text.substring(0, 3)),
                    json.readTree(text.substring(4).replace('\'', '"')));
        } catch (JsonProcessingException invalid) {
            throw new IllegalArgumentException(invalid);
        }
    }

    private static String store(String id, String logo, String extra) {
        return "200 {'id':'" + id + "','featuredProductIds':[],'logoUrl':" + logo + ",'bannerUrl':null" + extra + "}";
    }

    @Test
    void idsAndInlinePhotosAreConvertedAndNothingElseIsForgiven() {
        String id = LegacyIds.toUuid(ID, LegacyIds.STORE).toString();
        String legacy = store(ID, "'data:image/png;base64,AAAA'", ",'rating':4.50");
        assertThat(compare(ShadowCase.Kind.STORE, true, legacy, store(id, "'https://cdn.test/a.png'", ",'rating':4.5"))
                .matches()).isTrue();

        assertThat(compare(ShadowCase.Kind.STORE, true, legacy, store(id, "null", ",'rating':4.5")).differences())
                .singleElement().asString().contains("/logoUrl");
        assertThat(compare(ShadowCase.Kind.STORE, true, legacy, store(id, "'/a.png'", ",'rating':4.4")).differences())
                .singleElement().asString().contains("/rating");
        assertThat(compare(ShadowCase.Kind.STORE, true, legacy,
                store(id, "'/a.png'", ",'rating':4.5,'email':'x'")).differences())
                .containsExactly("/email: expected nothing but was \"x\"");
        assertThat(compare(ShadowCase.Kind.STORE, true, legacy, "404 {}").matches()).isFalse();
    }

    @Test
    void theNewNameIsTheOnlyTextThatMayDiffer() {
        String id = LegacyIds.toUuid(ID, LegacyIds.STORE).toString();
        String legacy = store(ID, "null", ",'verificationExplanation':'KhmerCraft has approved it'");

        ShadowComparator.Result renamed = compare(ShadowCase.Kind.STORE, true, legacy,
                store(id, "null", ",'verificationExplanation':'Psara has approved it'"));
        assertThat(renamed.differences()).isEmpty();
        assertThat(renamed.accepted()).containsExactly(AcceptedDifference.PUBLIC_NAME);
        assertThat(compare(ShadowCase.Kind.STORE, true, legacy,
                store(id, "null", ",'verificationExplanation':'Psara has seen it'")).matches()).isFalse();
    }

    @Test
    void errorsCompareTheirCodeAndMessage() {
        String notFound = "404 {'error':{'code':'STORE_NOT_FOUND','message':'Store not found'}}";
        assertThat(compare(ShadowCase.Kind.STORE, false, notFound, notFound).matches()).isTrue();
        assertThat(compare(ShadowCase.Kind.STORE, false, notFound, notFound.replace("Store not", "Not")).matches())
                .isFalse();
    }

    @Test
    void collectionsOfAnUnknownStoreMustBe404() {
        ShadowComparator.Result result = compare(ShadowCase.Kind.COLLECTIONS, false, "200 {'collections':[]}",
                "404 {'error':{'code':'STORE_NOT_FOUND'}}");
        assertThat(result.matches()).isTrue();
        assertThat(result.accepted()).containsExactly(AcceptedDifference.UNKNOWN_STORE);
        assertThat(compare(ShadowCase.Kind.COLLECTIONS, false, "200 {'collections':[]}", "200 {'collections':[]}")
                .matches()).isFalse();
    }

    @Test
    void aCollectionLosesItsUnpublishedProductsAndGainsTheMainPhoto() {
        String legacy = "200 {'collections':[{'id':'" + ID + "','storeId':'" + ID + "','coverImage':'','productIds':['"
                + OTHER_ID + "','" + ID + "','" + ID + "'],'products':[{'id':'" + OTHER_ID + "','imageUrl':''},{'id':'"
                + ID + "','imageUrl':''},{'id':'" + ID + "','imageUrl':''}],'productCount':3}]}";
        String actual = "200 {'collections':[{'id':'" + LegacyIds.toUuid(ID, LegacyIds.STORE_COLLECTION)
                + "','storeId':'" + LegacyIds.toUuid(ID, LegacyIds.STORE) + "','coverImage':'','productIds':['"
                + PRODUCT + "'],'products':[{'id':'" + PRODUCT + "','imageUrl':'https://cdn.test/a.webp'}]"
                + ",'productCount':1}]}";

        ShadowComparator.Result result = compare(ShadowCase.Kind.COLLECTIONS, true, legacy, actual);
        assertThat(result.differences()).isEmpty();
        assertThat(result.accepted()).containsExactly(
                AcceptedDifference.UNPUBLISHED_HIDDEN, AcceptedDifference.COLLECTION_PHOTO);

        assertThat(compare(ShadowCase.Kind.COLLECTIONS, true, legacy, actual.replace("'productCount':1",
                "'productCount':3")).matches()).isFalse();
        assertThat(compare(ShadowCase.Kind.COLLECTIONS, true, legacy, "200 {'collections':[]}").matches()).isFalse();
    }

    @Test
    void sellersMayTradePlacesOnlyWhenTheySoldTheSame() {
        String first = LegacyIds.toUuid(ID, LegacyIds.USER).toString();
        String second = LegacyIds.toUuid(OTHER_ID, LegacyIds.USER).toString();
        String legacy = sellers(ID, 5, OTHER_ID, 5, 2);

        ShadowComparator.Result swapped = compare(ShadowCase.Kind.SELLERS, true, legacy, sellers(second, 5, first, 5, 2));
        assertThat(swapped.differences()).isEmpty();
        assertThat(swapped.accepted()).containsExactly(AcceptedDifference.ORDER_OF_EQUAL_ROWS);

        assertThat(compare(ShadowCase.Kind.SELLERS, true, sellers(ID, 5, OTHER_ID, 4, 2),
                sellers(second, 4, first, 5, 2)).differences()).containsExactly("sellers: not in the order of soldCount");
        assertThat(compare(ShadowCase.Kind.SELLERS, true, legacy, sellers(first, 5, second, 5, 9)).matches()).isFalse();
    }

    @Test
    void aSuspendedSellerMayBeListedButNoSellerMayBeMissing() {
        String first = LegacyIds.toUuid(ID, LegacyIds.USER).toString();
        String one = "200 {'sellers':[{'id':'%s','soldCount':5}],'total':1}";
        String two = sellers(UUID.randomUUID().toString(), 9, first, 5, 2);

        ShadowComparator.Result extra = compare(ShadowCase.Kind.SELLERS, true, one.formatted(ID), two);
        assertThat(extra.matches()).isTrue();
        assertThat(extra.accepted()).contains(AcceptedDifference.ACCOUNT_STATUS);
        assertThat(compare(ShadowCase.Kind.SELLERS, true, sellers(ID, 5, OTHER_ID, 4, 2), one.formatted(first))
                .matches()).isFalse();
    }

    private static String sellers(String a, int soldByA, String b, int soldByB, int total) {
        return "200 {'sellers':[{'id':'" + a + "','soldCount':" + soldByA + "},{'id':'" + b + "','soldCount':" + soldByB
                + "}],'total':" + total + "}";
    }
}
