package cc.orthrus.quadrature.core.connected;

/**
 * An image: its pixels row by row from the top, one int each, as ARGB with straight (not premultiplied) alpha.
 * Animation frames lie one below another. The array is not copied.
 */
public record Pixels(int width, int height, int[] data) {

    public Pixels {
        if (width < 1 || height < 1 || data.length != (long) width * height) {
            throw new IllegalArgumentException(
                "An image of " + width + " x " + height + " cannot hold " + data.length + " pixels");
        }
    }

    /** The pixel {@code x} from the left and {@code y} from the top. */
    public int at(int x, int y) {
        return data[y * width + x];
    }
}
