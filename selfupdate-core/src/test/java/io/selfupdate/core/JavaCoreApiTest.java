package io.selfupdate.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

/** Compiles and runs the documented Java usage of the core API. */
public class JavaCoreApiTest {

    /** The parser example from CUSTOM_BACKEND.md. */
    static final class MyCustomUpdateParser implements UpdateResponseParser {
        @Override
        public UpdateInfo parse(String responseBody) throws UpdateParseException {
            String[] parts = responseBody.split(";");
            if (parts.length != 3) {
                throw new UpdateParseException("Expected three fields");
            }
            return new UpdateInfo.Builder()
                    .setVersionCode(Long.parseLong(parts[0]))
                    .setVersionName(parts[1])
                    .setDownloadUrl(parts[2])
                    .build();
        }
    }

    @Test
    public void configBuilderWorksFromJava() {
        MyCustomUpdateParser parser = new MyCustomUpdateParser();
        SelfUpdateConfig config = new SelfUpdateConfig.Builder()
                .setAppId("com.example.myapp")
                .setUpdateUrl("https://example.com/api/v1/releases/latest")
                .setCheckOnInitialize(false)
                .setCheckOnAppStart(true)
                .setAutomaticCheckInterval(6, TimeUnit.HOURS)
                .setVerifyChecksum(true)
                .addHeader("X-Api-Version", "1")
                .setHeaderProvider(() -> Collections.singletonMap("Authorization", "Bearer token"))
                .setConnectTimeout(10, TimeUnit.SECONDS)
                .setReadTimeout(20, TimeUnit.SECONDS)
                .setRetryPolicy(new RetryPolicy(5))
                .setResponseParser(parser)
                .build();
        assertTrue(config.isCheckOnAppStart());
        assertSame(parser, config.getResponseParser());
    }

    @Test
    public void statesAndErrorsAreReadableWithoutCasting() throws Exception {
        UpdateInfo info = new MyCustomUpdateParser().parse("2;2.0;https://example.com/a.apk");
        UpdateState state = new UpdateState.Failed(
                new UpdateError(UpdateErrorCode.NETWORK_ERROR, "offline"), info);
        switch (state.getType()) {
            case FAILED:
                assertEquals(UpdateErrorCode.NETWORK_ERROR, state.getError().getCode());
                assertTrue(state.getError().isRecoverable());
                assertNull(state.getError().getHttpStatus());
                assertEquals(2L, state.getUpdateInfo().getVersionCode());
                break;
            default:
                throw new AssertionError(state);
        }
        assertTrue(UpdatePolicy.isUpdateAvailable(1, info));
    }
}
