package com.hypeman.media.model;

/**
 * What to do to a clip's video when it's processed, besides the trim. Every part is optional.
 *
 * @param crop    the part of the frame to keep, as fractions of the frame after rotating; null keeps it all
 * @param rotate  clockwise: 0, 90, 180 or 270
 * @param flip    mirror left to right, for a selfie that came out flipped
 * @param stillMs where the still comes from, in ms from the start of the kept part; null picks one
 * @param gainDb  a boost from 0 to {@value #MAX_GAIN_DB} dB on top of the loudness every clip gets
 */
public record VideoEdits(Crop crop, Integer rotate, Boolean flip, Integer stillMs, Double gainDb) {

    public static final double MAX_GAIN_DB = 6;
    /** Smaller than this and the picture would be a few pixels across. */
    static final double MIN_CROP = 0.1;

    /** @param x and y the top left corner; all four are fractions of the frame, 0 to 1 */
    public record Crop(double x, double y, double width, double height) {
    }

    public int rotation() {
        return rotate == null ? 0 : rotate;
    }

    public boolean flipped() {
        return Boolean.TRUE.equals(flip);
    }

    public double gain() {
        return gainDb == null ? 0 : gainDb;
    }

    /** Nothing to do: the same as no edits at all. */
    public boolean isEmpty() {
        return crop == null && rotation() == 0 && !flipped() && stillMs == null && gain() == 0;
    }

    /** What's wrong with these edits, for the uploader, or null. */
    public String problem() {
        if (rotation() % 90 != 0 || rotation() < 0 || rotation() > 270) {
            return "Rotate by 90, 180 or 270 degrees.";
        }
        if (gain() < 0 || gain() > MAX_GAIN_DB) {
            return "The volume boost can be up to 6 dB.";
        }
        if (stillMs != null && stillMs < 0) {
            return "The still must be within the part you keep.";
        }
        if (crop != null) {
            double eps = 1e-6;
            boolean inside = crop.x() >= 0 && crop.y() >= 0 && crop.x() + crop.width() <= 1 + eps && crop.y() + crop.height() <= 1 + eps;
            if (!inside || crop.width() < MIN_CROP || crop.height() < MIN_CROP) {
                return "The crop must be inside the picture and at least a tenth of it each way.";
            }
        }
        return null;
    }
}
