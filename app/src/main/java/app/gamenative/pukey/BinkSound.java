package app.gamenative.pukey;

/**
 * Decodes the sound blocks in the game's music files: Bink Audio as Unreal packs it. The method is the
 * one in FFmpeg's binkaudio decoder (LGPL 2.1+); the volume steps and signs are stored a little differently.
 */
final class BinkSound {
    private static final int[] RUNS = {2, 3, 4, 5, 6, 8, 9, 10, 11, 12, 13, 14, 15, 16, 32, 64};
    private static final int[] EDGES = {
        100, 200, 300, 400, 510, 630, 770, 920, 1080, 1270, 1480, 1720, 2000, 2320, 2700, 3150, 3700, 4400, 5300,
        6400, 7700, 9500, 12000, 15500, 24500,
    };

    final int channels;
    /** New samples per channel in each block. */
    final int step;
    private final int size;
    private final int overlap;
    private final int[] bands;
    private final float[] steps = new float[96];
    private final float[][] wave;
    private final float[][] tail;
    private final float[] re;
    private final float[] im;
    private final float[] turnCos;
    private final float[] turnSin;
    private boolean first = true;

    private byte[] data;
    private int bit;

    BinkSound(int rate, int channels) {
        this.channels = channels;
        size = rate < 22050 ? 512 : rate < 44100 ? 1024 : 2048;
        overlap = size / 16;
        step = size - overlap;
        int half = (rate + 1) / 2;
        int n = 1;
        while (n < 25 && half > EDGES[n - 1]) n++;
        bands = new int[n + 1];
        bands[0] = 2;
        for (int i = 1; i < n; i++) bands[i] = EDGES[i - 1] * size / half & ~1;
        bands[n] = size;
        for (int i = 0; i < 96; i++) steps[i] = (float) (Math.exp(i * .15289164787221953823) * Math.sqrt(size) / 32768);
        wave = new float[channels][size];
        tail = new float[channels][overlap];
        re = new float[size];
        im = new float[size];
        turnCos = new float[size];
        turnSin = new float[size];
        for (int i = 0; i < size; i++) {
            turnCos[i] = (float) Math.cos(Math.PI * i / (2 * size));
            turnSin[i] = (float) Math.sin(Math.PI * i / (2 * size));
        }
    }

    private int take(int n) {
        int v = 0;
        for (int i = 0; i < n; ) {
            int at = bit >> 3;
            int b = at < data.length ? data[at] & 255 : 0;
            int got = Math.min(8 - (bit & 7), n - i);
            v |= (b >> (bit & 7) & (1 << got) - 1) << i;
            i += got;
            bit += got;
        }
        return v;
    }

    private float number() {
        int power = take(5);
        float v = (float) Math.scalb((double) take(23), power - 23);
        return take(1) == 1 ? -v : v;
    }

    /** One block to [step] samples per channel, interleaved. */
    void decode(byte[] block, short[] to) {
        data = block;
        bit = 2;
        float[] q = new float[bands.length];
        for (int ch = 0; ch < channels; ch++) {
            float[] w = wave[ch];
            java.util.Arrays.fill(w, 0);
            w[0] = number() * steps[0];
            w[1] = number() * steps[0];
            for (int i = 0; i < bands.length - 1; i++) q[i] = steps[Math.min(take(7), 95)];
            int k = 0;
            float now = q[0];
            for (int i = 2; i < size; ) {
                int end = Math.min(size, i + (take(1) == 1 ? RUNS[take(4)] * 8 : 8));
                int width = take(4);
                if (width == 0) {
                    i = end;
                    while (bands[k] < i) now = q[k++];
                } else {
                    // All sizes of the group, then the signs of those that aren't zero.
                    for (int j = i; j < end; j++) w[j] = take(width);
                    for (; i < end; i++) {
                        if (bands[k] == i) now = q[k++];
                        if (w[i] != 0) w[i] *= take(1) == 1 ? -now : now;
                    }
                }
            }
            w[0] *= 2;
            waves(w);
            if (!first) {
                int n = overlap * channels;
                for (int i = 0, j = ch; i < overlap; i++, j += channels) w[i] = (tail[ch][i] * (n - j) + w[i] * j) / n;
            }
            System.arraycopy(w, step, tail[ch], 0, overlap);
            for (int i = 0; i < step; i++) {
                to[i * channels + ch] = (short) Math.max(-32768, Math.min(32767, Math.round(w[i] * GAIN)));
            }
        }
        first = false;
    }

    int bitsRead() {
        return bit;
    }

    /** The loudest moment of all tracks just fits. */
    private static final float GAIN = 110;

    /** x[0]/2 + sum of x[k] cos(pi k (2i+1) / 2n), through a complex transform of the same length. */
    private void waves(float[] x) {
        int n = size;
        for (int k = 0; k < n; k++) {
            float a = x[k];
            float b = k == 0 ? 0 : -x[n - k];
            re[k] = (a * turnCos[k] - b * turnSin[k]) / 2;
            im[k] = (a * turnSin[k] + b * turnCos[k]) / 2;
        }
        for (int i = 1, j = 0; i < n; i++) {
            int m = n >> 1;
            for (; (j & m) != 0; m >>= 1) j ^= m;
            j ^= m;
            if (i < j) {
                float t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            int h = len / 2;
            int jump = n * 4 / len;
            for (int j = 0; j < h; j++) {
                // e^(2 pi i j / len), from the quarter-wave tables.
                int t = j * jump;
                float c = t < n ? turnCos[t] : -turnSin[t - n];
                float s = t < n ? turnSin[t] : turnCos[t - n];
                for (int i = j; i < n; i += len) {
                    float br = re[i + h] * c - im[i + h] * s;
                    float bi = re[i + h] * s + im[i + h] * c;
                    re[i + h] = re[i] - br;
                    im[i + h] = im[i] - bi;
                    re[i] += br;
                    im[i] += bi;
                }
            }
        }
        for (int i = 0; i < n / 2; i++) {
            x[2 * i] = re[i];
            x[2 * i + 1] = re[n - 1 - i];
        }
    }
}
