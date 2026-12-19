package com.courier.modules.shipment.application.bulk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Reads a Bulk Booking file into rows of text, and writes its blank template.
 *
 * <p>Only reading happens here: whether a row can be booked is decided by
 * {@link BulkRowMapper} and the booking preview. Cells come back as the operator sees
 * them in Excel: a pincode typed as a number is {@code "411001"}, a phone number is not
 * {@code "9.87E+09"}, a date cell is {@code yyyy-MM-dd}.
 */
@Component
public class BulkBookingExcel {

    public static final int MAX_ROWS = 500;

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE;

    public BulkParseResult parse(InputStream in, BulkMode mode) {
        XSSFWorkbook wb;
        try {
            wb = new XSSFWorkbook(in);
        } catch (IOException | RuntimeException e) {
            return BulkParseResult.error("This is not an .xlsx file.");
        }
        try (wb) {
            return read(wb.getSheetAt(0), mode);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private BulkParseResult read(Sheet sheet, BulkMode mode) {
        DataFormatter fmt = new DataFormatter(Locale.ROOT);
        Row header = null;
        for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum() && r >= 0; r++) {
            if (!blank(sheet.getRow(r), fmt)) {
                header = sheet.getRow(r);
                break;
            }
        }
        if (header == null) {
            return BulkParseResult.error("The file is empty.");
        }

        Map<String, BulkColumn> byHeader = new HashMap<>();
        for (BulkColumn c : BulkColumn.forMode(mode)) {
            byHeader.put(BulkColumn.normalise(c.header()), c);
        }
        Map<BulkColumn, Integer> columns = new LinkedHashMap<>();
        for (Cell c : header) {
            BulkColumn column = byHeader.get(BulkColumn.normalise(text(c, fmt)));
            if (column != null) {
                columns.putIfAbsent(column, c.getColumnIndex());
            }
        }
        List<String> missing = new ArrayList<>();
        for (BulkColumn c : BulkColumn.forMode(mode)) {
            if (c.required(mode) && !columns.containsKey(c)) {
                missing.add("Column \"" + c.header() + "\" is missing.");
            }
        }
        if (!missing.isEmpty()) {
            return new BulkParseResult(List.of(), missing);
        }

        List<BulkRow> rows = new ArrayList<>();
        for (int r = header.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            Map<String, String> cells = new LinkedHashMap<>();
            columns.forEach((column, index) -> {
                String value = row == null ? "" : text(row.getCell(index), fmt);
                if (!value.isEmpty()) {
                    cells.put(column.key(), value);
                }
            });
            if (!cells.isEmpty()) {
                rows.add(new BulkRow(r + 1, cells));
            }
        }
        if (rows.size() > MAX_ROWS) {
            return BulkParseResult.error("The file has " + rows.size() + " rows; the limit is " + MAX_ROWS
                    + ". Split it into smaller files.");
        }
        return new BulkParseResult(rows, List.of());
    }

    private static boolean blank(Row row, DataFormatter fmt) {
        if (row == null) {
            return true;
        }
        for (Cell c : row) {
            if (!text(c, fmt).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** The cell as the operator reads it, trimmed. */
    static String text(Cell cell, DataFormatter fmt) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (type == CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                return cell.getLocalDateTimeCellValue().toLocalDate().format(ISO);
            }
            return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
        }
        if (type == CellType.STRING) {
            return cell.getStringCellValue().strip();
        }
        if (type == CellType.BOOLEAN) {
            return String.valueOf(cell.getBooleanCellValue());
        }
        return cell.getCellType() == CellType.FORMULA ? "" : fmt.formatCellValue(cell).strip();
    }

    /** A blank file of this mode: the header row and one example row. */
    public byte[] template(BulkMode mode) {
        List<BulkColumn> columns = BulkColumn.forMode(mode);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Bookings");
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle headerStyle = wb.createCellStyle();
            headerStyle.setFont(bold);
            CellStyle textStyle = wb.createCellStyle();
            textStyle.setDataFormat(wb.createDataFormat().getFormat("@"));

            Row header = sheet.createRow(0);
            Row example = sheet.createRow(1);
            for (int i = 0; i < columns.size(); i++) {
                BulkColumn c = columns.get(i);
                Cell h = header.createCell(i);
                h.setCellValue(c.header());
                h.setCellStyle(headerStyle);
                Cell e = example.createCell(i);
                e.setCellValue(EXAMPLE.getOrDefault(c, ""));
                e.setCellStyle(textStyle);
                sheet.setDefaultColumnStyle(i, textStyle);
            }
            for (int i = 0; i < columns.size(); i++) {
                sheet.autoSizeColumn(i);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final Map<BulkColumn, String> EXAMPLE = Map.ofEntries(
            Map.entry(BulkColumn.SENDER_NAME, "Ravi Traders"),
            Map.entry(BulkColumn.SENDER_PHONE, "9876543210"),
            Map.entry(BulkColumn.SENDER_ADDRESS, "Shop 1, MG Road, Pune"),
            Map.entry(BulkColumn.SENDER_PINCODE, "411001"),
            Map.entry(BulkColumn.RECEIVER_NAME, "Asha Stores"),
            Map.entry(BulkColumn.RECEIVER_PHONE, "9123456789"),
            Map.entry(BulkColumn.RECEIVER_ADDRESS, "Lane 2, Andheri, Mumbai"),
            Map.entry(BulkColumn.RECEIVER_PINCODE, "400053"),
            Map.entry(BulkColumn.SERVICE_TYPE, "Surface"),
            Map.entry(BulkColumn.TYPE, "PARCEL"),
            Map.entry(BulkColumn.PIECES, "1"),
            Map.entry(BulkColumn.WEIGHT_KG, "2.5"),
            Map.entry(BulkColumn.INVOICE_NO, "INV-001"),
            Map.entry(BulkColumn.INVOICE_DATE, "2026-12-19"),
            Map.entry(BulkColumn.INVOICE_VALUE, "1500"),
            Map.entry(BulkColumn.REMARKS, "Handle with care"));
}
