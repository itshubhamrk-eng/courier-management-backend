package com.courier.modules.shipment.application.bulk;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class BulkBookingExcelTest {

    private final BulkBookingExcel excel = new BulkBookingExcel();

    private static final String[] CASH_HEADERS = {
            "Sender Name", "Sender Phone", "Sender Address", "Sender Pincode",
            "Receiver Name", "Receiver Phone", "Receiver Address", "Receiver Pincode",
            "Service Type", "Pieces", "Weight (kg)", "Invoice Value"};

    /** Builds an .xlsx: first array is the header row, then data rows; null row = blank row. */
    private static ByteArrayInputStream workbook(Object[]... rows) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Bookings");
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("dd-mm-yyyy"));
            for (int r = 0; r < rows.length; r++) {
                if (rows[r] == null) {
                    continue;
                }
                Row row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    Object v = rows[r][c];
                    if (v == null) {
                        continue;
                    }
                    var cell = row.createCell(c);
                    if (v instanceof Number n) {
                        cell.setCellValue(n.doubleValue());
                    } else if (v instanceof LocalDate d) {
                        cell.setCellValue(d);
                        cell.setCellStyle(dateStyle);
                    } else {
                        cell.setCellValue(v.toString());
                    }
                }
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    private static Object[] cashRow(String receiver) {
        return new Object[]{"Ravi", "9876543210", "Shop 1, Pune", "411001",
                receiver, "9123456789", "Lane 2, Mumbai", "400001", "SFC", "2", "3.5", "1500"};
    }

    @Test
    void parsesCashFileByHeaderNameInAnyOrder() throws IOException {
        Object[] header = {" receiver name ", "SENDER NAME", "Sender Phone", "Sender Address", "Sender Pincode",
                "Receiver Phone", "Receiver Address", "Receiver Pincode", "Service Type", "Pieces",
                "Weight (kg)", "Invoice Value", "Something Else"};
        Object[] data = {"Asha", "Ravi", "9876543210", "Shop 1", "411001", "9123456789", "Lane 2", "400001",
                "SFC", "2", "3.5", "1500", "ignored"};

        BulkParseResult result = excel.parse(workbook(header, data), BulkMode.CASH);

        assertThat(result.fileErrors()).isEmpty();
        assertThat(result.rows()).hasSize(1);
        BulkRow row = result.rows().get(0);
        assertThat(row.rowNo()).isEqualTo(2);
        assertThat(row.get(BulkColumn.RECEIVER_NAME)).isEqualTo("Asha");
        assertThat(row.get(BulkColumn.SENDER_NAME)).isEqualTo("Ravi");
        assertThat(row.get(BulkColumn.WEIGHT_KG)).isEqualTo("3.5");
        assertThat(row.cells()).doesNotContainKey("somethingElse");
    }

    @Test
    void missingRequiredColumnIsFileError() throws IOException {
        Object[] header = {"Sender Name", "Sender Phone", "Sender Address",
                "Receiver Name", "Receiver Phone", "Receiver Address", "Receiver Pincode",
                "Service Type", "Pieces", "Weight (kg)", "Invoice Value"};

        BulkParseResult result = excel.parse(workbook(header, new Object[]{"x"}), BulkMode.CASH);

        assertThat(result.fileErrors()).contains("Column \"Sender Pincode\" is missing.");
        assertThat(result.rows()).isEmpty();
    }

    @Test
    void tbbIgnoresSenderColumns() throws IOException {
        Object[] header = {"Sender Name", "Receiver Name", "Receiver Phone", "Receiver Address", "Receiver Pincode",
                "Service Type", "Pieces", "Weight (kg)", "Invoice Value"};
        Object[] data = {"Ravi", "Asha", "9123456789", "Lane 2", "400001", "SFC", "1", "1", "100"};

        BulkParseResult result = excel.parse(workbook(header, data), BulkMode.TBB);

        assertThat(result.fileErrors()).isEmpty();
        assertThat(result.rows().get(0).cells()).doesNotContainKey("senderName").containsEntry("receiverName", "Asha");
    }

    @Test
    void numericAndDateCellsReadAsShown() throws IOException {
        Object[] header = {"Sender Name", "Sender Phone", "Sender Address", "Sender Pincode",
                "Receiver Name", "Receiver Phone", "Receiver Address", "Receiver Pincode",
                "Service Type", "Pieces", "Weight (kg)", "Invoice Value", "Invoice Date"};
        Object[] data = {"Ravi", 9876543210L, "Shop 1", 411001, "Asha", 9123456789L, "Lane 2", 400001,
                "SFC", 2, 3.5, 1500, LocalDate.of(2026, 12, 1)};

        BulkRow row = excel.parse(workbook(header, data), BulkMode.CASH).rows().get(0);

        assertThat(row.get(BulkColumn.SENDER_PINCODE)).isEqualTo("411001");
        assertThat(row.get(BulkColumn.SENDER_PHONE)).isEqualTo("9876543210");
        assertThat(row.get(BulkColumn.PIECES)).isEqualTo("2");
        assertThat(row.get(BulkColumn.WEIGHT_KG)).isEqualTo("3.5");
        assertThat(row.get(BulkColumn.INVOICE_DATE)).isEqualTo("2026-12-01");
    }

    @Test
    void blankRowsSkipped() throws IOException {
        Object[] spaces = {"  ", " ", null, ""};
        BulkParseResult result = excel.parse(workbook(CASH_HEADERS, cashRow("A"), null, spaces, cashRow("B"), null),
                BulkMode.CASH);

        assertThat(result.fileErrors()).isEmpty();
        assertThat(result.rows()).extracting(BulkRow::rowNo).containsExactly(2, 5);
        assertThat(result.rows().get(1).get(BulkColumn.RECEIVER_NAME)).isEqualTo("B");
    }

    @Test
    void moreThan500RowsRefused() throws IOException {
        List<Object[]> rows = new ArrayList<>();
        rows.add(CASH_HEADERS);
        for (int i = 0; i < 501; i++) {
            rows.add(cashRow("R" + i));
        }

        BulkParseResult result = excel.parse(workbook(rows.toArray(Object[][]::new)), BulkMode.CASH);

        assertThat(result.fileErrors()).containsExactly("The file has 501 rows; the limit is 500. Split it into smaller files.");
        assertThat(result.rows()).isEmpty();
    }

    @Test
    void notAnExcelFileRefused() {
        BulkParseResult result = excel.parse(
                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), BulkMode.CASH);

        assertThat(result.fileErrors()).containsExactly("This is not an .xlsx file.");
        assertThat(result.rows()).isEmpty();
    }

    @Test
    void templateHasModeHeadersAndExampleRow() throws IOException {
        BulkParseResult cash = excel.parse(new ByteArrayInputStream(excel.template(BulkMode.CASH)), BulkMode.CASH);
        assertThat(cash.fileErrors()).isEmpty();
        assertThat(cash.rows()).hasSize(1);

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel.template(BulkMode.TBB)))) {
            List<String> headers = new ArrayList<>();
            wb.getSheetAt(0).getRow(0).forEach(c -> headers.add(c.getStringCellValue()));
            assertThat(headers).doesNotContain("Sender Name").contains("Receiver Name", "Invoice Value");
        }
    }
}
