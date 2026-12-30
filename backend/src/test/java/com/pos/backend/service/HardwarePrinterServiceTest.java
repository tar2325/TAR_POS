package com.pos.backend.service;

import com.pos.backend.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class HardwarePrinterServiceTest {

    private final HardwarePrinterService service = new HardwarePrinterService();

    @Test
    @DisplayName("builds ESC/POS drawer-only kick pulse payload")
    void shouldBuildDrawerPayload() {
        byte[] payload = service.buildEscPosPayload("drawer", null, null, null);
        // ESC @ (2 bytes) + ESC p 0 0x3C 0x78 (5 bytes) = 7 bytes
        assertArrayEquals(new byte[]{0x1B, 0x40, 0x1B, 'p', '0', 0x3C, 0x78}, payload);
    }

    @Test
    @DisplayName("builds ESC/POS 58mm receipt + drawer payload")
    void shouldBuildReceiptAndDrawerPayload() {
        int height = 4;
        byte[] bitmap = new byte[48 * height];
        String b64 = Base64.getEncoder().encodeToString(bitmap);

        byte[] payload = service.buildEscPosPayload("both", 384, height, b64);

        // Starts with ESC @
        assertEquals(0x1B, payload[0]);
        assertEquals(0x40, payload[1]);
        // Raster header GS v 0 0
        assertEquals(0x1D, payload[2]);
        assertEquals('v', payload[3]);
        assertEquals('0', payload[4]);
        assertEquals(0x00, payload[5]);
        // Stride = 48 (0x30, 0x00), rows = 4 (0x04, 0x00)
        assertEquals(48, payload[6]);
        assertEquals(0, payload[7]);
        assertEquals(4, payload[8]);
        assertEquals(0, payload[9]);
        // Ends with ESC p 0 0x3C 0x78
        int n = payload.length;
        assertEquals(0x1B, payload[n - 5]);
        assertEquals('p', payload[n - 4]);
        assertEquals('0', payload[n - 3]);
        assertEquals(0x3C, payload[n - 2]);
        assertEquals(0x78, payload[n - 1]);
    }

    @Test
    @DisplayName("rejects non-58mm width for Xprinter XP-58")
    void shouldRejectNon58mmWidth() {
        String b64 = Base64.getEncoder().encodeToString(new byte[72 * 2]);
        assertThrows(BusinessException.class,
                () -> service.buildEscPosPayload("receipt", 576, 2, b64));
    }
}
