package dev.khmercraft.media.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class MediaDomainTest {

    @Test
    void gettersAndSettersWork() {
        MediaAsset asset = new MediaAsset();
        UUID id = UUID.randomUUID();
        asset.setId(id);
        asset.setLegacyId("65f000000000000000000001");
        asset.setStoreId(id);
        assertThat(asset.getId()).isEqualTo(id);
        assertThat(asset.getLegacyId()).isEqualTo("65f000000000000000000001");
        assertThat(asset.getStoreId()).isEqualTo(id);

        MediaVariant variant = new MediaVariant();
        variant.setId(id);
        variant.setMediaId(id);
        variant.setWidth(220);
        variant.setHeight(220);
        variant.setByteSize(1234L);
        assertThat(variant.getId()).isEqualTo(id);
        assertThat(variant.getMediaId()).isEqualTo(id);
        assertThat(variant.getWidth()).isEqualTo(220);
        assertThat(variant.getHeight()).isEqualTo(220);
        assertThat(variant.getByteSize()).isEqualTo(1234L);

        UploadSession session = new UploadSession();
        session.setId(id);
        session.setMediaId(id);
        session.setPresignedUrl("https://s3.test/put");
        assertThat(session.getId()).isEqualTo(id);
        assertThat(session.getMediaId()).isEqualTo(id);
        assertThat(session.getPresignedUrl()).isEqualTo("https://s3.test/put");
    }
}
