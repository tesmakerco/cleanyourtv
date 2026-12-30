package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class HaUrlTest {
    @Test
    public void takesHomeAndTailnetAddresses() {
        assertNotNull(HaUrl.parse("http://192.168.1.10:8123"));
        assertNotNull(HaUrl.parse("http://192.168.1.10:8123/"));
        assertNotNull(HaUrl.parse("http://10.0.0.1:8123"));
        assertNotNull(HaUrl.parse("http://172.16.0.1:8123"));
        assertNotNull(HaUrl.parse("http://100.64.0.1:8123"));
        assertNotNull(HaUrl.parse("https://home.example.ts.net:8123"));
        assertNotNull(HaUrl.parse("https://home.example.com"));
    }

    @Test
    public void refusesPlainHttpOutsideTheHome() {
        assertNull(HaUrl.parse("http://home.example.com:8123"));
        assertNull(HaUrl.parse("http://203.0.113.5:8123"));
        assertNull(HaUrl.parse("http://172.32.0.1:8123"));
        assertNull(HaUrl.parse("http://100.63.1.1:8123"));
        assertNull(HaUrl.parse("http://100.128.0.1:8123"));
        assertNull(HaUrl.parse("http://192.168.1.999:8123"));
    }

    @Test
    public void refusesAnythingThatIsNotAnOrigin() {
        assertNull(HaUrl.parse("http://192.168.1.10"));
        assertNull(HaUrl.parse("https://192.168.1.10:8123"));
        assertNull(HaUrl.parse("http://user:pass@192.168.1.10:8123"));
        assertNull(HaUrl.parse("http://192.168.1.10:8123/lovelace"));
        assertNull(HaUrl.parse("ftp://192.168.1.10:8123"));
        assertNull(HaUrl.parse(""));
        assertNull(HaUrl.parse(null));
    }
}
