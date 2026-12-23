package com.courier.modules.pod.application.provider;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

/**
 * Server-side fallback for the QR cross-check: if the delivery app didn't scan the label's QR
 * live (or the operator's device has no camera access), the same QR is very often visible
 * inside the POD photo itself (the label is usually photographed alongside the parcel/
 * signature) — this decodes it from the already-uploaded photo bytes, no extra capture step
 * required. Best-effort only: a POD photo with no visible/decodable QR is not an error, just a
 * {@code null} result, since {@link HeuristicPodVerificationProvider} already has two other
 * independent identifiers (typed AWB/shipment number) to cross-check against.
 */
public final class PodQrDecoder {

    private PodQrDecoder() {
    }

    public static String decode(byte[] photoBytes) {
        if (photoBytes == null || photoBytes.length == 0) {
            return null;
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(photoBytes));
            if (image == null) {
                return null;
            }
            int width = image.getWidth();
            int height = image.getHeight();
            int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
            String text = read(pixels, width, height);
            // A photo taken sideways puts a printed barcode on its side; TRY_HARDER cannot turn
            // an RGB source, so try once more with the pixels turned a quarter.
            return text != null ? text : read(rotate90(pixels, width, height), height, width);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** TRY_HARDER: without it the reader checks only a few rows around the image centre, and in
     *  a phone photo of a receipt the barcode is almost never there. */
    private static final Map<DecodeHintType, Object> HINTS = new EnumMap<>(Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE));

    private static String read(int[] pixels, int width, int height) {
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width, height, pixels)));
        try {
            return new MultiFormatReader().decode(bitmap, HINTS).getText();
        } catch (NotFoundException e) {
            return null;
        }
    }

    private static int[] rotate90(int[] pixels, int width, int height) {
        int[] out = new int[pixels.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                out[x * height + (height - 1 - y)] = pixels[y * width + x];
            }
        }
        return out;
    }
}
