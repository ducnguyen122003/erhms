package com.erhms.workspace;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static com.erhms.workspace.WorkflowData.invalid;

/**
 * Face descriptors are computed in the browser by face-api.js (FaceRecognitionNet): 128 numbers per face.
 * Two descriptors of the same person are close in Euclidean distance (typically below 0.45), different
 * people are usually above 0.6. The server stores descriptors and performs every match itself.
 */
final class FaceDescriptors {
    static final int LENGTH = 128;
    static final int BYTES = LENGTH * Float.BYTES;
    static final int MAX_PHOTO_BYTES = 200 * 1024;
    private static final String JPEG_DATA_URL = "data:image/jpeg;base64,";

    private FaceDescriptors() {}

    /** Result of comparing a probe face with the registered faces of a group of students. */
    record Match(Kind kind, Long studentId, double distance) {
        enum Kind { MATCH, UNKNOWN, AMBIGUOUS }
    }

    static float[] parse(Object raw, String field) {
        String message = "Dữ liệu khuôn mặt không hợp lệ: cần đúng " + LENGTH + " giá trị đặc trưng.";
        if (!(raw instanceof List<?> values) || values.size() != LENGTH) throw invalid(field, message);
        float[] descriptor = new float[LENGTH];
        double norm = 0;
        for (int i = 0; i < LENGTH; i++) {
            if (!(values.get(i) instanceof Number number)) throw invalid(field, message);
            double value = number.doubleValue();
            if (!Double.isFinite(value) || Math.abs(value) > 10) throw invalid(field, message);
            descriptor[i] = (float) value;
            norm += value * value;
        }
        if (norm < 1e-6) throw invalid(field, message);
        return descriptor;
    }

    static byte[] encode(float[] descriptor) {
        ByteBuffer buffer = ByteBuffer.allocate(BYTES);
        for (float value : descriptor) buffer.putFloat(value);
        return buffer.array();
    }

    static float[] decode(byte[] bytes) {
        if (bytes == null || bytes.length != BYTES) throw new IllegalStateException("Stored face descriptor has an unexpected size");
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        float[] descriptor = new float[LENGTH];
        for (int i = 0; i < LENGTH; i++) descriptor[i] = buffer.getFloat();
        return descriptor;
    }

    static double distance(float[] first, float[] second) {
        double sum = 0;
        for (int i = 0; i < LENGTH; i++) {
            double difference = first[i] - second[i];
            sum += difference * difference;
        }
        return Math.sqrt(sum);
    }

    static double nearest(float[] probe, List<float[]> samples) {
        double best = Double.POSITIVE_INFINITY;
        for (float[] sample : samples) best = Math.min(best, distance(probe, sample));
        return best;
    }

    /**
     * Picks the student whose closest sample is nearest to the probe. The best candidate must be within
     * {@code threshold} and clearly closer than the runner-up (by {@code margin}); otherwise nobody is chosen,
     * because recording attendance for the wrong learner is worse than asking them to scan again.
     */
    static Match match(float[] probe, Map<Long, List<float[]>> samplesByStudent, double threshold, double margin) {
        Long bestStudent = null;
        double best = Double.POSITIVE_INFINITY, runnerUp = Double.POSITIVE_INFINITY;
        for (var entry : samplesByStudent.entrySet()) {
            double distance = nearest(probe, entry.getValue());
            if (distance < best) {
                runnerUp = best;
                best = distance;
                bestStudent = entry.getKey();
            } else if (distance < runnerUp) {
                runnerUp = distance;
            }
        }
        if (bestStudent == null || best > threshold) return new Match(Match.Kind.UNKNOWN, null, best);
        if (runnerUp - best < margin) return new Match(Match.Kind.AMBIGUOUS, null, best);
        return new Match(Match.Kind.MATCH, bestStudent, best);
    }

    /** Accepts only the small JPEG face crop produced by the web client. */
    static byte[] photo(Object raw, String field) {
        if (!(raw instanceof String text) || !text.startsWith(JPEG_DATA_URL)) {
            throw invalid(field, "Ảnh khuôn mặt phải là ảnh JPEG do hệ thống cắt từ ảnh gốc.");
        }
        String encoded = text.substring(JPEG_DATA_URL.length());
        if (encoded.length() > (MAX_PHOTO_BYTES / 3 + 1) * 4) throw invalid(field, "Ảnh khuôn mặt vượt quá 200 KB.");
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException exception) {
            throw invalid(field, "Ảnh khuôn mặt không hợp lệ.");
        }
        boolean jpeg = bytes.length > 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF;
        if (!jpeg || bytes.length > MAX_PHOTO_BYTES) throw invalid(field, "Ảnh khuôn mặt không hợp lệ.");
        return bytes;
    }

    /** A friendlier 0–100 figure for the operator; the decision itself always uses the distance. */
    static long similarity(double distance) {
        if (!Double.isFinite(distance)) return 0;
        return Math.max(0, Math.min(100, Math.round((1 - distance) * 100)));
    }
}
