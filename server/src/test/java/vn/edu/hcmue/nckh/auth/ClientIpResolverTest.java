package vn.edu.hcmue.nckh.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientIpResolverTest {

    private final ClientIpResolver resolver = new ClientIpResolver();

    @Test
    void resolve_UsesRemoteAddrAndIgnoresRawXForwardedForHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.42");
        request.addHeader("X-Forwarded-For", "198.51.100.99");

        assertEquals("203.0.113.42", resolver.resolve(request));
    }

    @Test
    void normalize_HandlesIpv4MappedIpv6ZoneAndNullInputs() {
        assertEquals("127.0.0.1", resolver.normalize("::ffff:127.0.0.1"));
        assertEquals("203.0.113.5", resolver.normalize("::FFFF:203.0.113.5"));
        assertEquals("::1", resolver.normalize("0:0:0:0:0:0:0:1"));
        assertEquals("fe80::1", resolver.normalize("fe80::1%eth0"));
        assertEquals(ClientIpResolver.UNKNOWN_IP, resolver.normalize(null));
        assertEquals(ClientIpResolver.UNKNOWN_IP, resolver.normalize("   "));
        assertEquals(ClientIpResolver.UNKNOWN_IP, resolver.resolve(null));
    }
}
