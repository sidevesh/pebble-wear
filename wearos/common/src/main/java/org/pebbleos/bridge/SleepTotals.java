package org.pebbleos.bridge;
import java.util.*;
/** Union measured sleeping intervals so duplicate/overlapping sessions cannot double count. */
public final class SleepTotals {
    public record Span(long startMillis, long endMillis) {}
    public static List<Span> merge(List<Span> input) {
        var spans = new ArrayList<>(input);
        spans.removeIf(s -> s.endMillis <= s.startMillis);
        spans.sort(Comparator.comparingLong(Span::startMillis));
        List<Span> merged = new ArrayList<>();
        long start = 0, end = 0;
        boolean first = true;
        for (Span span : spans) {
            if (first) { start = span.startMillis; end = span.endMillis; first = false; }
            else if (span.startMillis <= end) end = Math.max(end, span.endMillis);
            else { merged.add(new Span(start,end)); start = span.startMillis; end = span.endMillis; }
        }
        if (!first) merged.add(new Span(start,end));
        return merged;
    }
    public static long seconds(List<Span> input) {
        long total = 0;
        for (Span span : merge(input)) total += span.endMillis - span.startMillis;
        return total/1000;
    }
    private SleepTotals() {}
}
