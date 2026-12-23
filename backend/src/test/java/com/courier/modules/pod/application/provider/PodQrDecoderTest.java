package com.courier.modules.pod.application.provider;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.oned.Code128Writer;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A phone photo of a printed receipt: the shipment-number barcode is a small part of a big
 * image and almost never near its centre — the case bulk POD upload depends on.
 */
class PodQrDecoderTest {

    private static final String NUMBER = "PUN-000123";

    @Test
    void readsABarcodeAwayFromTheCentreOfALargePhoto() throws IOException {
        assertThat(PodQrDecoder.decode(png(photo(0)))).isEqualTo(NUMBER);
    }

    @Test
    void readsASlightlyTiltedBarcode() throws IOException {
        assertThat(PodQrDecoder.decode(png(photo(4)))).isEqualTo(NUMBER);
    }

    @Test
    void readsABarcodeInAPhotoTakenSideways() throws IOException {
        assertThat(PodQrDecoder.decode(png(photo(90)))).isEqualTo(NUMBER);
    }

    @Test
    void returnsNullWhenThereIsNoBarcode() throws IOException {
        BufferedImage blank = new BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB);
        assertThat(PodQrDecoder.decode(png(blank))).isNull();
    }

    /** A 3000x4000 "photo" with text lines and a 400px-wide receipt barcode near the top right. */
    private static BufferedImage photo(double angleDeg) {
        BitMatrix m = new Code128Writer().encode(NUMBER, BarcodeFormat.CODE_128, 400, 100);
        BufferedImage barcode = new BufferedImage(m.getWidth(), m.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < m.getWidth(); x++) {
            for (int y = 0; y < m.getHeight(); y++) {
                barcode.setRGB(x, y, m.get(x, y) ? 0x000000 : 0xFFFFFF);
            }
        }
        BufferedImage img = new BufferedImage(3000, 4000, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 3000, 4000);
        g.setColor(Color.BLACK);
        g.setFont(new Font("SansSerif", Font.PLAIN, 40));
        for (int i = 0; i < 60; i++) {
            g.drawString("Received above shipment in good order and condition " + i, 100, 200 + i * 60);
        }
        AffineTransform t = new AffineTransform();
        t.translate(1800, 600);
        t.rotate(Math.toRadians(angleDeg));
        g.drawImage(barcode, t, null);
        g.dispose();
        return img;
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
