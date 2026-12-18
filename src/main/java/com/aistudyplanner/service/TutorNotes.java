package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Material;
import com.aistudyplanner.service.nlp.DocumentIntelligenceService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.regex.Pattern;

/** Only actual document text or image pixels count as evidence. */
record TutorNotes(String source, String jpeg, String scope, String problem) {
    private static final Pattern PAGE = Pattern.compile("(?i)\\b(?:pages?|pg\\.?|p\\.)\\s*#?\\s*(\\d{1,6})\\b(?:\\s*(?:-|–|to)\\s*(\\d{1,6})\\b)?");
    private static final Pattern MARK = Pattern.compile("(?m)^--- \\[Page (\\d+)\\] ---");
    private static final int LIMIT = 10500;
    private static final int EDGE = 1700;

    private static TutorNotes unavailable(String reason) {
        return new TutorNotes(null, null, null, reason);
    }

    static TutorNotes read(Material m, String question, DocumentIntelligenceService files) {
        String name = Objects.toString(m.getFileName(), "").toLowerCase(Locale.ROOT);
        boolean pdf = name.endsWith(".pdf") || Objects.toString(m.getFileType(), "").contains("pdf");
        boolean image = DocumentIntelligenceService.isImage(m);
        var pageMatch = PAGE.matcher(question);
        int page = pdf && pageMatch.find() ? Integer.parseInt(pageMatch.group(1)) : -1;
        int last = page >= 0 && pageMatch.group(2) != null ? Integer.parseInt(pageMatch.group(2)) : page;
        String text = m.getExtractedText();
        String metadata = "Document: " + Objects.toString(m.getTitle(), name) + "\n"
                + (m.getSubject() == null ? "" : "Subject: " + m.getSubject().getSubjectName() + "\n");
        try {
            // Recover legacy or still-processing uploads directly, without waiting for topic extraction.
            if (!image && !DocumentIntelligenceService.hasContent(text, m.getTitle()) && files != null && !pdf) {
                text = files.extractDocumentText(m, null);
            }
            if (pdf && (page >= 0 || !DocumentIntelligenceService.hasContent(text, m.getTitle())
                    || text.length() == 20000 || text.length() >= 200000 || text.contains("--- [Page 100] ---"))) {
                byte[] bytes = files == null ? null : files.readMaterial(m);
                if (bytes != null) {
                    try (var doc = Loader.loadPDF(bytes)) {
                        int count = doc.getNumberOfPages();
                        if (page == 0 || page > count || last > count || count == 0) {
                            return unavailable("This PDF has " + count + " pages. Choose a page in that range.");
                        }
                        if (last < page || last - page > 3)
                            return unavailable("Choose up to four consecutive pages, for example pages 2–4.");
                        if (last > page) return spread(metadata, doc, page, last);
                        if (page > 0 || !DocumentIntelligenceService.hasContent(text, m.getTitle())) {
                            int n = page > 0 ? page : 1;
                            var stripper = new org.apache.pdfbox.text.PDFTextStripper();
                            stripper.setSortByPosition(true);
                            stripper.setStartPage(n);
                            stripper.setEndPage(n);
                            String single = stripper.getText(doc);
                            String label = "Page " + n + " of " + count + " only";
                            if (page > 0 && DocumentIntelligenceService.hasContent(single, m.getTitle())) {
                                return excerpt(metadata, "--- [Page " + n + "] ---\n" + single, question, label);
                            }
                            if (!DocumentIntelligenceService.hasContent(single, m.getTitle())) {
                                if (page < 0 && count > 1) return spread(metadata, doc, 1, count);
                                return picture(metadata, render(doc, n, EDGE), label);
                            }
                        }
                        String full = files.extractTextFromPdfBytes(bytes);
                        if (DocumentIntelligenceService.hasContent(full, m.getTitle())) text = full;
                    }
                } else if (page >= 0) {
                    if (last > page) return unavailable("I can't open the original PDF. Ask for one page at a time.");
                    String pageText = selectPage(Objects.toString(text, ""), page);
                    if (!DocumentIntelligenceService.hasContent(pageText, m.getTitle()))
                        return unavailable("I couldn't read that page. Attach a clear photo of the page or paste the question.");
                    return excerpt(metadata, pageText, question, "Page " + page + " only");
                }
            }
            if (image && files != null) {
                var bytes = files.readMaterial(m);
                if (bytes != null) return picture(metadata, decode(bytes), "Attached image");
            }
            if (!image && DocumentIntelligenceService.hasContent(text, m.getTitle())) {
                String chapters = Objects.toString(m.getExtractedChapters(), "");
                if (!chapters.isBlank() && !chapters.equals("[]"))
                    metadata += "Index for navigation only: " + chapters.substring(0, Math.min(500, chapters.length())) + "\n";
                return excerpt(metadata, text, question, pdf ? "Readable PDF text" : "Extracted text");
            }
        } catch (Exception unreadable) {
            // Never substitute an unrelated document, guessed syllabus or raw provider error.
        }
        return unavailable("I couldn't read the contents of this attachment. If it just uploaded, try again in a moment. "
                + "Otherwise attach a clear JPG or PNG of the question, upload a searchable PDF, or paste the equation.");
    }

    private static BufferedImage render(org.apache.pdfbox.pdmodel.PDDocument doc, int page, int edge) throws Exception {
        var box = doc.getPage(page - 1).getCropBox();
        float scale = Math.min(3f, edge / Math.max(box.getWidth(), box.getHeight()));
        if (!(scale > 0) || !Float.isFinite(scale)) throw new IllegalArgumentException();
        var renderer = new PDFRenderer(doc);
        renderer.setSubsamplingAllowed(true);
        return renderer.renderImage(page - 1, scale);
    }

    // One bounded vision request, with visible page numbers and an explicit coverage label.
    private static TutorNotes spread(String header, org.apache.pdfbox.pdmodel.PDDocument doc, int first, int last)
            throws Exception {
        int count = doc.getNumberOfPages();
        int size = Math.min(4, last - first + 1);
        int width = 1024, height = 1220;
        var sheet = new BufferedImage(width * 2, height * ((size + 1) / 2), BufferedImage.TYPE_INT_RGB);
        var labels = new StringJoiner(", ");
        var g = sheet.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            g.setColor(Color.BLACK);
            g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, 26));
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            for (int i = 0; i < size; i++) {
                int page = first + Math.round(i * (last - first) / (float)(size - 1));
                labels.add(String.valueOf(page));
                int x = width * (i % 2), y = height * (i / 2);
                var image = render(doc, page, height - 48);
                double factor = Math.min(1.0, (width - 12.0) / image.getWidth());
                int w = (int)(image.getWidth() * factor), h = (int)(image.getHeight() * factor);
                g.drawString("Page " + page, x + 12, y + 32);
                g.drawImage(image, x + (width - w) / 2, y + 40, w, h, null);
            }
        } finally { g.dispose(); }
        String scope = (last - first + 1 > size ? "Sampled pages " : "Pages ") + labels + " of " + count;
        return encode(header + "Only the labelled pages are visible. For detail ask for one page by number.\n", sheet, scope);
    }

    private static String selectPage(String text, int page) {
        var pages = MARK.matcher(text);
        int from = -1;
        while (pages.find()) {
            if (from >= 0) return text.substring(from, pages.start());
            if (Integer.parseInt(pages.group(1)) == page) from = pages.start();
        }
        return from < 0 ? "" : text.substring(from);
    }

    /** Sample across the whole file for summaries. Rank passages for focused questions. */
    private static TutorNotes excerpt(String header, String text, String question, String scope) {
        if (text.length() > LIMIT) {
            var terms = new HashSet<>(Arrays.asList(question.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")));
            terms.removeIf(w -> w.length() < 3 || Set.of("the","and","this","from","what","your","please","notes","explain","study","material","attached").contains(w));
            boolean summary = question.matches("(?is).*\\b(summari[zs]e|summary|overview|revise|flashcards)\\b.*");
            int chunk = 1200;
            Map<Integer,Integer> scores = new LinkedHashMap<>();
            for (int start=0; start<text.length(); start+=chunk) {
                String part = text.substring(start, Math.min(text.length(), start+chunk)).toLowerCase(Locale.ROOT);
                scores.put(start, (int)terms.stream().filter(part::contains).count());
            }
            var selected = new TreeSet<Integer>();
            if (!summary) scores.entrySet().stream().filter(e -> e.getValue() > 0)
                    .sorted(Map.Entry.<Integer,Integer>comparingByValue().reversed()).limit(7)
                    .forEach(e -> selected.add(e.getKey()));
            int remaining = 7-selected.size();
            for (int i=0;i<remaining;i++) selected.add((scores.size()-1)*i/Math.max(1,remaining-1)*chunk);
            StringBuilder excerpts = new StringBuilder();
            for (int start : selected) {
                int end = Math.min(text.length(), start+chunk+180);
                excerpts.append(text, Math.max(0, start-80), end).append("\n[…]\n");
            }
            text = excerpts.toString();
            scope += " · selected excerpts";
        }
        return new TutorNotes(header + "Coverage: " + scope + "\nSource text:\n" + text, null, scope, null);
    }

    private static BufferedImage decode(byte[] bytes) throws Exception {
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException();
            var reader = readers.next();
            try {
                reader.setInput(input);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if ((long) w*h > 50000000L) throw new IllegalArgumentException();
                var param = reader.getDefaultReadParam();
                int sub = Math.max(1,Math.max(w,h)/EDGE);
                param.setSourceSubsampling(sub,sub,0,0);
                return reader.read(0,param);
            } finally { reader.dispose(); }
        }
    }

    private static TutorNotes picture(String header, BufferedImage input, String scope) throws Exception {
        double scale = Math.min(1.0, (double)EDGE / Math.max(input.getWidth(), input.getHeight()));
        int w = (int)(input.getWidth()*scale), h = (int)(input.getHeight()*scale);
        var rgb = new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        var g = rgb.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0,0,w,h);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(input,0,0,w,h,null);
        } finally { g.dispose(); }
        return encode(header, rgb, scope);
    }

    private static TutorNotes encode(String header, BufferedImage rgb, String scope) throws Exception {
        var out = new ByteArrayOutputStream();
        if (!ImageIO.write(rgb,"jpg",out)) throw new IllegalStateException();
        return new TutorNotes(header+"Coverage: "+scope+"\nRead the actual image. Transcribe equations before solving.",
                Base64.getEncoder().encodeToString(out.toByteArray()), scope, null);
    }
}
