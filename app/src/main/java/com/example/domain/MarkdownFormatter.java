package com.example.domain;

import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.LeadingMarginSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight, Unicode/Bengali-safe Markdown formatter for Android TextView.
 * Renders headings (#), bullet lists (* / -), ***bold italic***, **bold**, *italic*,
 * _italic_, ~~strikethrough~~, and `inline code` without external dependencies.
 * Safe to invoke repeatedly during live SSE token streaming.
 */
public final class MarkdownFormatter {

    private static final Pattern HEADING_PATTERN = Pattern.compile("^(#{1,4})\\s+(.+)$");
    private static final Pattern BULLET_PATTERN = Pattern.compile("^(\\s*)[*-]\\s+(.+)$");

    private MarkdownFormatter() {}

    @NonNull
    public static CharSequence format(@Nullable String rawText) {
        if (rawText == null || rawText.isEmpty()) {
            return "";
        }

        String normalized = rawText.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        SpannableStringBuilder out = new SpannableStringBuilder();

        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            String line = lines[i];
            int lineStart = out.length();

            Matcher headingMatcher = HEADING_PATTERN.matcher(line);
            if (headingMatcher.matches()) {
                int level = headingMatcher.group(1) != null ? headingMatcher.group(1).length() : 2;
                String headingBody = headingMatcher.group(2) != null ? headingMatcher.group(2) : "";
                appendInlineMarkdown(out, headingBody);
                int lineEnd = out.length();
                if (lineEnd > lineStart) {
                    out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    float scale = level == 1 ? 1.18f : (level == 2 ? 1.12f : 1.06f);
                    out.setSpan(new RelativeSizeSpan(scale), lineStart, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                continue;
            }

            Matcher bulletMatcher = BULLET_PATTERN.matcher(line);
            if (bulletMatcher.matches()) {
                String indent = bulletMatcher.group(1) != null ? bulletMatcher.group(1) : "";
                String itemBody = bulletMatcher.group(2) != null ? bulletMatcher.group(2) : "";
                int indentDepth = Math.min(2, indent.length() / 2);
                int firstMarginPx = 6 + indentDepth * 22;
                int restMarginPx = firstMarginPx + 26;

                out.append("• ");
                appendInlineMarkdown(out, itemBody);
                int lineEnd = out.length();
                if (lineEnd > lineStart) {
                    out.setSpan(new LeadingMarginSpan.Standard(firstMarginPx, restMarginPx),
                            lineStart, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                continue;
            }

            appendInlineMarkdown(out, line);
        }

        return out;
    }

    /**
     * Parses inline Markdown markers safely in a single pass:
     * `code`, ***bold italic***, **bold**, ~~strike~~, *italic*, and _italic_.
     * Supports Bengali/Unicode words and punctuation directly adjacent to markers (e.g. **ডেমো**, **পোশাক:**, *ডেমো*).
     */
    private static void appendInlineMarkdown(@NonNull SpannableStringBuilder out, @NonNull String text) {
        int len = text.length();
        int i = 0;

        while (i < len) {
            char c = text.charAt(i);

            // Escaped marker (e.g. \* or \_)
            if (c == '\\' && i + 1 < len) {
                char next = text.charAt(i + 1);
                if (next == '*' || next == '_' || next == '`' || next == '~' || next == '#') {
                    out.append(next);
                    i += 2;
                    continue;
                }
            }

            // Inline code: `code`
            if (c == '`') {
                int close = text.indexOf('`', i + 1);
                if (close > i + 1) {
                    int spanStart = out.length();
                    out.append(text, i + 1, close);
                    out.setSpan(new TypefaceSpan("monospace"), spanStart, out.length(),
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = close + 1;
                    continue;
                }
            }

            // Bold + Italic: ***text***
            if (c == '*' && i + 2 < len && text.charAt(i + 1) == '*' && text.charAt(i + 2) == '*') {
                int close = findClosingMarker(text, "***", i + 3);
                if (close > i + 3) {
                    int spanStart = out.length();
                    appendInlineMarkdown(out, text.substring(i + 3, close));
                    if (out.length() > spanStart) {
                        out.setSpan(new StyleSpan(Typeface.BOLD_ITALIC), spanStart, out.length(),
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    i = close + 3;
                    continue;
                }
            }

            // Bold: **text**
            if (c == '*' && i + 1 < len && text.charAt(i + 1) == '*') {
                int close = findClosingMarker(text, "**", i + 2);
                if (close > i + 2) {
                    int spanStart = out.length();
                    appendInlineMarkdown(out, text.substring(i + 2, close));
                    if (out.length() > spanStart) {
                        out.setSpan(new StyleSpan(Typeface.BOLD), spanStart, out.length(),
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    i = close + 2;
                    continue;
                }
            }

            // Strikethrough: ~~text~~
            if (c == '~' && i + 1 < len && text.charAt(i + 1) == '~') {
                int close = findClosingMarker(text, "~~", i + 2);
                if (close > i + 2) {
                    int spanStart = out.length();
                    appendInlineMarkdown(out, text.substring(i + 2, close));
                    if (out.length() > spanStart) {
                        out.setSpan(new StrikethroughSpan(), spanStart, out.length(),
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    i = close + 2;
                    continue;
                }
            }

            // Italic: *text* (must not have space immediately after opening * or before closing *)
            if (c == '*' && (i + 1 < len) && text.charAt(i + 1) != '*' && !Character.isWhitespace(text.charAt(i + 1))) {
                int close = findClosingSingleStar(text, i + 1);
                if (close > i + 1) {
                    int spanStart = out.length();
                    appendInlineMarkdown(out, text.substring(i + 1, close));
                    if (out.length() > spanStart) {
                        out.setSpan(new StyleSpan(Typeface.ITALIC), spanStart, out.length(),
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    i = close + 1;
                    continue;
                }
            }

            // Italic with underscore: _text_ (avoid breaking snake_case tokens inside words/URLs)
            if (c == '_' && (i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1)))
                    && (i + 1 < len) && text.charAt(i + 1) != '_' && !Character.isWhitespace(text.charAt(i + 1))) {
                int close = findClosingUnderscore(text, i + 1);
                if (close > i + 1) {
                    int spanStart = out.length();
                    appendInlineMarkdown(out, text.substring(i + 1, close));
                    if (out.length() > spanStart) {
                        out.setSpan(new StyleSpan(Typeface.ITALIC), spanStart, out.length(),
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    i = close + 1;
                    continue;
                }
            }

            out.append(c);
            i++;
        }
    }

    private static int findClosingMarker(@NonNull String text, @NonNull String marker, int fromIndex) {
        int mLen = marker.length();
        int idx = fromIndex;
        while (idx <= text.length() - mLen) {
            int found = text.indexOf(marker, idx);
            if (found < 0) return -1;
            // Ensure non-empty trimmed content inside markers
            if (found > fromIndex && !text.substring(fromIndex, found).trim().isEmpty()) {
                return found;
            }
            idx = found + mLen;
        }
        return -1;
    }

    private static int findClosingSingleStar(@NonNull String text, int fromIndex) {
        int len = text.length();
        for (int j = fromIndex; j < len; j++) {
            if (text.charAt(j) == '*') {
                // Skip ** pairs inside single-star spans
                if (j + 1 < len && text.charAt(j + 1) == '*') {
                    j++;
                    continue;
                }
                if (j > fromIndex && !Character.isWhitespace(text.charAt(j - 1))) {
                    return j;
                }
            }
        }
        return -1;
    }

    private static int findClosingUnderscore(@NonNull String text, int fromIndex) {
        int len = text.length();
        for (int j = fromIndex; j < len; j++) {
            if (text.charAt(j) == '_') {
                boolean validAfter = (j + 1 >= len) || !Character.isLetterOrDigit(text.charAt(j + 1));
                if (validAfter && j > fromIndex && !Character.isWhitespace(text.charAt(j - 1))) {
                    return j;
                }
            }
        }
        return -1;
    }
}
