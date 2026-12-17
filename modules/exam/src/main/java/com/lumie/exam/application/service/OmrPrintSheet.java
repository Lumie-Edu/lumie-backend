package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.domain.exception.ExamErrorCode;

import com.lumie.exam.domain.vo.OmrTemplateCell;
import com.lumie.exam.domain.vo.OmrTemplateDocument;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/** A4 at 300 dpi. Keep registration marks in their own printable margin. */
record OmrPrintSheet(byte[] bytes, String mime) {
    private static final int SHORT_EDGE = 2480;
    private static final int LONG_EDGE = 3508;
    private static final int INSET = 60;
    private static final int MARK = 48;
    private static final int MARGIN = INSET + MARK + 24;
    private static final int MAX_BYTES = 5 * 1024 * 1024;

    record Rendered(OmrPrintSheet image, OmrTemplateDocument document) {}

    static Rendered render(BufferedImage source, boolean png, OmrTemplateDocument document) throws IOException {
        int sw = source.getWidth(), sh = source.getHeight();
        if (document.width() != sw || document.height() != sh) {
            throw new BusinessException(ExamErrorCode.INVALID_OMR_IMAGE);
        }
        int width = sw > sh ? LONG_EDGE : SHORT_EDGE;
        int height = sw > sh ? SHORT_EDGE : LONG_EDGE;
        double scale = Math.min((width - 2.0 * MARGIN) / sw, (height - 2.0 * MARGIN) / sh);
        int w = Math.max(1, (int) Math.round(sw * scale));
        int h = Math.max(1, (int) Math.round(sh * scale));
        int left = (width - w) / 2, top = (height - h) / 2;
        double sx = (double) w / sw, sy = (double) h / sh;
        var cells = document.cells().stream().map(c -> new OmrTemplateCell(
                c.kind(), left + c.x() * sx, top + c.y() * sy, c.question(), c.value(), c.column(), c.place(),
                scaled(c.width(), sx), scaled(c.height(), sy))).toList();
        var box = document.nameBox();
        double near = INSET + (MARK - 1) / 2.0;
        double right = width - 1 - near, bottom = height - 1 - near;
        var corners = List.of(
                new OmrTemplateDocument.CornerMark(near, near, MARK, MARK),
                new OmrTemplateDocument.CornerMark(right, near, MARK, MARK),
                new OmrTemplateDocument.CornerMark(right, bottom, MARK, MARK),
                new OmrTemplateDocument.CornerMark(near, bottom, MARK, MARK));
        var fitted = new OmrTemplateDocument(width, height, cells, document.sourcePhoneColumns(),
                document.suggestedPhoneExcludedColumn(), box == null ? null : new OmrTemplateDocument.NameBox(
                (left + box.left() * w) / width, (top + box.top() * h) / height,
                (left + box.right() * w) / width, (top + box.bottom() * h) / height), corners);
        var page = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = page.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source, left, top, w, h, null);
            graphics.setColor(Color.BLACK);
            for (var corner : corners) {
                graphics.fillRect((int) (corner.x() - (MARK - 1) / 2.0),
                        (int) (corner.y() - (MARK - 1) / 2.0), MARK, MARK);
            }
        } finally {
            graphics.dispose();
        }
        return new Rendered(encode(page, png), fitted);
    }

    private static Integer scaled(Integer size, double scale) {
        return size == null ? null : Math.max(1, (int) Math.round(size * scale));
    }

    private static OmrPrintSheet encode(BufferedImage page, boolean png) throws IOException {
        var output = new ByteArrayOutputStream();
        if (png) {
            ImageIO.write(page, "png", output);
            if (output.size() <= MAX_BYTES) return new OmrPrintSheet(output.toByteArray(), "image/png");
            output.reset();
        }
        ImageIO.write(page, "jpeg", output);
        if (output.size() > MAX_BYTES) throw new BusinessException(ExamErrorCode.INVALID_OMR_IMAGE);
        return new OmrPrintSheet(output.toByteArray(), "image/jpeg");
    }
}
