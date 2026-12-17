package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback;
import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerCell;
import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback.WorkerDraft;
import com.lumie.exam.application.port.out.OmrStoragePort;
import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.OmrTemplateAnalysisJob;
import com.lumie.exam.domain.entity.OmrTemplateRegistration;
import com.lumie.exam.domain.vo.OmrTemplateDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OmrPrintSheetTest {
    @ParameterizedTest
    @CsvSource({"png,200,100,3508,2480,true", "jpeg,100,200,2480,3508,false"})
    void rendersFourMarksAndDiscardsOnlyUnusedObject(String format, int w, int h,
            int printWidth, int printHeight, boolean applied) throws Exception {
        var source = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(source, format, bytes);
        byte[] raw = bytes.toByteArray();
        String key = "academy/source." + format;
        String digest = OmrTemplateService.sha256(raw);
        var exam = mock(Exam.class);
        when(exam.getId()).thenReturn(42L);
        var registration = OmrTemplateRegistration.create(exam);
        ReflectionTestUtils.setField(registration, "id", 7L);
        long generation = registration.beginAnalysis(key, digest);
        var job = OmrTemplateAnalysisJob.create(registration, "academy", generation, key, digest, "test");
        var repo = mock(OmrTemplateAnalysisJobPersistencePort.class);
        when(repo.findById(1L)).thenReturn(Optional.of(job));
        when(repo.findByIdForUpdate(1L)).thenReturn(applied ? Optional.of(job) : Optional.empty());
        var store = mock(OmrStoragePort.class);
        when(store.getObject(key)).thenReturn(raw);
        var processor = new OmrTemplateCallbackProcessor(new OmrTemplateCallbackProcessor.Tx(repo), store, mock(com.lumie.exam.application.port.out.OmrServicePort.class));
        var draft = new WorkerDraft(w, h, false, null, null, List.of(
                new WorkerCell("objective", w / 2.0, h / 2.0, "1", 1, null, null, 4, 6),
                new WorkerCell("objective", 10, 10, "2", 1, null, null, null, null)),
                applied ? List.of(0.1, 0.1, 0.9, 0.9) : null, null);
        var callback = new OmrTemplateAnalysisCallback(1L, 42L, "academy", digest, 1, true, draft, null);
        assertThat(processor.process(callback)).isEqualTo(applied);
        var output = ArgumentCaptor.forClass(byte[].class);
        var path = ArgumentCaptor.forClass(String.class);
        verify(store).putObject(path.capture(), output.capture(), eq("image/" + format));
        assertThat(path.getValue()).startsWith("academy/omr/library/7/");
        verify(store).deleteObjects(List.of(applied ? key : path.getValue()));
        var page = ImageIO.read(new ByteArrayInputStream(output.getValue()));
        assertThat(page.getWidth()).isEqualTo(printWidth);
        assertThat(page.getHeight()).isEqualTo(printHeight);
        for (int x : List.of(80, printWidth - 80)) {
            for (int y : List.of(80, printHeight - 80)) {
                assertThat(page.getRGB(x,y) & 255).isLessThan(10);
            }
        }
        if (applied) {
            assertThat(registration.getDraftSourceDigest()).isEqualTo(OmrTemplateService.sha256(output.getValue()));
            var document = registration.getDraftDocument();
            assertThat(document.cornerMarks()).containsExactly(
                    new OmrTemplateDocument.CornerMark(83.5, 83.5, 48, 48),
                    new OmrTemplateDocument.CornerMark(printWidth - 84.5, 83.5, 48, 48),
                    new OmrTemplateDocument.CornerMark(printWidth - 84.5, printHeight - 84.5, 48, 48),
                    new OmrTemplateDocument.CornerMark(83.5, printHeight - 84.5, 48, 48));
            var cell = document.cells().getFirst();
            assertThat(cell.x()).isEqualTo(printWidth / 2.0);
            assertThat(cell.y()).isEqualTo(printHeight / 2.0);
            assertThat(cell.width()).isGreaterThan(4);
            assertThat(document.nameBox().left()).isGreaterThan(0.1);
            assertThat(processor.process(callback)).isFalse();
            verify(store, times(1)).getObject(key);
        } else {
            assertThat(registration.getDraftDocument()).isNull();
        }
    }

    @ParameterizedTest
    @CsvSource({"-0.1,0,1,1","0.5,0,0.5,1","0,0,1.1,1","0,-0.1,1,1","0,0.5,1,0.5","0,0,1,1.1"})
    void rejectsInvalidNameBounds(double left, double top, double right, double bottom) {
        assertThatThrownBy(() -> new OmrTemplateDocument.NameBox(left, top, right, bottom))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsIncompleteNameBoxAndMismatchedSourceDimensions() {
        for (var box : List.of(List.of(0.1), java.util.Arrays.asList(0.1, null, 0.8, 0.9))) {
            var draft = new WorkerDraft(10, 10, false, null, null, List.of(), box, null);
            assertThatThrownBy(draft::toDocument).isInstanceOf(BusinessException.class);
        }
        var source = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        for (var size : List.of(new int[]{9,10}, new int[]{10,9})) {
            var doc = new OmrTemplateDocument(size[0], size[1], List.of(), List.of(), null);
            assertThatThrownBy(() -> OmrPrintSheet.render(source, true, doc)).isInstanceOf(BusinessException.class);
        }
    }
}
