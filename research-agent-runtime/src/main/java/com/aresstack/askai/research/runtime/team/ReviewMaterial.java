package com.aresstack.askai.research.runtime.team;

/**
 * The source material of ONE search's review ({@code source_review_context}), and the way to shorten it when the
 * review request does not fit the model's context.
 *
 * <p>The material is the full rendering the host serves under the user's review settings. When the request would
 * not fit, {@link #within(int)} asks the host for a shorter rendering, in this order: first every source text is cut
 * to one common limit, so the longest texts lose the most and short texts stay whole, down to
 * {@value #FLOOR_CHARS} characters; then fewer sources are shown, the lowest ranked first (the host renders the
 * sources in rank order and says how many it left out), down to one. The host renders every variant itself, so the
 * text the model reads always has the host's own form; nothing here parses the material.</p>
 *
 * <p>A material without a {@link Renderer} (a fixed text) cannot be shortened: it fits or the review fails as
 * before.</p>
 */
public final class ReviewMaterial {

    /** The shortest a source text is cut to before sources are left out (about the first 80 words). */
    public static final int FLOOR_CHARS = 500;

    /** The binary search over the text limit stops when its interval is this narrow (characters). */
    private static final int STEP_CHARS = 16;

    /**
     * The host's rendering of the same material with lower limits: at most {@code maxSources} sources (0 = the
     * configured number) and at most {@code maxCharsPerSource} characters of each source text (0 = the configured
     * length). A limit above the configured one changes nothing. {@code null} when the host cannot render.
     */
    public interface Renderer {
        String render(int maxSources, int maxCharsPerSource);
    }

    /** A rendering that fits, and what was cut to get it. */
    public static final class Cut {
        private final String text;
        private final int fullChars;
        private final int charsPerSource;
        private final int sources;

        Cut(String text, int fullChars, int charsPerSource, int sources) {
            this.text = text;
            this.fullChars = fullChars;
            this.charsPerSource = charsPerSource;
            this.sources = sources;
        }

        public String getText() {
            return text;
        }

        /** True when the material had to be shortened. */
        public boolean isCut() {
            return charsPerSource > 0 || sources > 0;
        }

        /** The limit of each source text, 0 = not lowered. */
        public int getCharsPerSource() {
            return charsPerSource;
        }

        /** The number of sources shown, 0 = not lowered. */
        public int getSources() {
            return sources;
        }

        /** One line for the log: what was cut. */
        public String describe() {
            if (!isCut()) {
                return "review material sent whole (" + fullChars + " characters)";
            }
            StringBuilder line = new StringBuilder("review material shortened from ").append(fullChars)
                    .append(" to ").append(text.length()).append(" characters: ");
            if (charsPerSource > 0) {
                line.append("every source text cut to at most ").append(charsPerSource).append(" characters");
            }
            if (sources > 0) {
                line.append(charsPerSource > 0 ? ", only the " : "only the ").append(sources)
                        .append(sources == 1 ? " best-ranked source" : " best-ranked sources").append(" shown");
            }
            return line.toString();
        }
    }

    private final String full;
    private final Renderer renderer;
    /** The cut of the last {@link #within} that was sent, for the log; null = sent whole. */
    private volatile Cut used;
    /** The context the sent cut was fitted into, for the log. */
    private volatile int usedContext;

    private ReviewMaterial(String full, Renderer renderer) {
        this.full = full == null ? "" : full;
        this.renderer = renderer;
    }

    /** A material that cannot be shortened. */
    public static ReviewMaterial fixed(String text) {
        return new ReviewMaterial(text, null);
    }

    /** A material the host can render shorter. */
    public static ReviewMaterial of(String full, Renderer renderer) {
        return new ReviewMaterial(full, renderer);
    }

    public String full() {
        return full;
    }

    /** True when {@link #within} can shorten this material. */
    public boolean canShorten() {
        return renderer != null && !full.trim().isEmpty();
    }

    /**
     * The longest rendering of this material that is at most {@code maxChars} long: the whole material when it
     * is; else every source text cut to the highest common limit that fits (not below {@value #FLOOR_CHARS}); else
     * at that floor the most best-ranked sources that fit. {@code null} when even one source at the floor is
     * longer, or the material cannot be shortened.
     */
    public Cut within(int maxChars) {
        if (full.length() <= maxChars) {
            return new Cut(full, full.length(), 0, 0);
        }
        if (!canShorten() || maxChars <= 0) {
            return null;
        }
        String atFloor = render(0, FLOOR_CHARS);
        if (atFloor == null) {
            return null;
        }
        if (atFloor.length() <= maxChars) {
            // Largest common text limit that fits: fits at lo, does not fit at hi (the whole material does not).
            int lo = FLOOR_CHARS;
            String best = atFloor;
            int hi = Math.max(lo + 1, full.length());
            while (hi - lo > STEP_CHARS) {
                int mid = lo + (hi - lo) / 2;
                String text = render(0, mid);
                if (text == null) {
                    return null;
                }
                if (text.length() <= maxChars) {
                    lo = mid;
                    best = text;
                } else {
                    hi = mid;
                }
            }
            return new Cut(best, full.length(), lo, 0);
        }
        // Even every text at the floor is too long: leave out the lowest ranked sources.
        int upper = sourceBlocks(atFloor);
        String one = render(1, FLOOR_CHARS);
        if (one == null || one.length() > maxChars) {
            return null;
        }
        int lo = 1;
        String best = one;
        int hi = Math.max(2, upper);
        while (hi - lo > 1) {
            int mid = lo + (hi - lo) / 2;
            String text = render(mid, FLOOR_CHARS);
            if (text == null) {
                return null;
            }
            if (text.length() <= maxChars) {
                lo = mid;
                best = text;
            } else {
                hi = mid;
            }
        }
        // No text was cut when the floor rendering is the whole material (every text was already that short).
        return new Cut(best, full.length(), atFloor.equals(full) ? 0 : FLOOR_CHARS, lo);
    }

    /** Remember the cut that was sent and the context it was fitted into, for the log line of the review. */
    void markUsed(Cut cut, int contextTokens) {
        this.used = cut != null && cut.isCut() ? cut : null;
        this.usedContext = contextTokens;
    }

    /** What the review that was sent had to cut; {@code null} when it was sent whole (or not sent). */
    public Cut usedCut() {
        return used;
    }

    /** The log line of a review whose material was shortened; {@code null} when it was sent whole (or not sent). */
    public String usedNote() {
        Cut cut = used;
        return cut == null ? null : cut.describe() + " to fit the model's context of " + usedContext + " tokens";
    }

    private String render(int maxSources, int maxCharsPerSource) {
        try {
            return renderer.render(maxSources, maxCharsPerSource);
        } catch (RuntimeException unavailable) {
            System.err.println("[team-agent] review material could not be rendered shorter (sources "
                    + maxSources + ", characters per source " + maxCharsPerSource + "): " + unavailable);
            return null;
        }
    }

    /**
     * An upper bound of the number of sources in a rendering: the host starts every source with a line
     * {@code "--- <id>"}; a source text may contain such a line too, which only raises the bound.
     */
    static int sourceBlocks(String rendering) {
        int count = 0;
        int at = 0;
        while (at < rendering.length()) {
            if (rendering.startsWith("--- ", at)) {
                count++;
            }
            int next = rendering.indexOf('\n', at);
            if (next < 0) {
                break;
            }
            at = next + 1;
        }
        return Math.max(1, count);
    }
}
