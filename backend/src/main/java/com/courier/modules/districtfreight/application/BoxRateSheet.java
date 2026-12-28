package com.courier.modules.districtfreight.application;

import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.courier.modules.districtfreight.application.FreightSheetParsing.cellText;
import static com.courier.modules.districtfreight.application.FreightSheetParsing.normaliseHeader;

/** The box rate spreadsheet, shared by the customer and CP imports: its template and its rows. */
public final class BoxRateSheet {

    private static final List<String> TEMPLATE_HEADERS =
            List.of("District", "Pin Code", "Rate Per Box", "ODA Applicable", "ODA Charge");

    /** One non-blank row as text; a column the sheet lacks is "". {@code rowNumber} is Excel's. */
    public record Row(int rowNumber, String district, String pincode, String rate, String odaApplicable,
                      String odaCharge) {
    }

    private BoxRateSheet() {
    }

    public static byte[] template() {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Box Rates");
            org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
            for (int i = 0; i < TEMPLATE_HEADERS.size(); i++) {
                header.createCell(i).setCellValue(TEMPLATE_HEADERS.get(i));
                sheet.setColumnWidth(i, 18 * 256);
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static List<Row> read(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessRuleException("Choose an Excel file to import.");
        }
        DataFormatter formatter = new DataFormatter();
        try (InputStream in = file.getInputStream(); Workbook workbook = WorkbookFactory.create(in)) {
            Sheet sheet = workbook.getSheetAt(0);
            Map<String, Integer> columns = readHeader(sheet, formatter);

            List<Row> rows = new ArrayList<>();
            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                org.apache.poi.ss.usermodel.Row excelRow = sheet.getRow(r);
                if (excelRow == null) {
                    continue;
                }
                Function<String, String> value = column -> columns.containsKey(column)
                        ? valueOf(excelRow.getCell(columns.get(column)), formatter) : "";
                Row row = new Row(r + 1, value.apply("district"),
                        value.apply("pincode").replaceFirst("\\.0+$", ""), value.apply("rate"),
                        value.apply("odaApplicable"), value.apply("odaCharge"));
                if (!(row.district() + row.pincode() + row.rate() + row.odaApplicable() + row.odaCharge())
                        .isBlank()) {
                    rows.add(row);
                }
            }
            if (rows.isEmpty()) {
                throw new BusinessRuleException(
                        "No data rows found. Check the sheet has a header row and at least one rate row.");
            }
            return rows;
        } catch (IOException | IllegalArgumentException e) {
            throw new BusinessRuleException("Could not read the Excel file: " + e.getMessage());
        }
    }

    /** Column index by purpose, from the first row. Other columns are ignored. */
    private static Map<String, Integer> readHeader(Sheet sheet, DataFormatter formatter) {
        Map<String, Integer> columns = new HashMap<>();
        org.apache.poi.ss.usermodel.Row header = sheet.getRow(sheet.getFirstRowNum());
        if (header != null) {
            for (Cell cell : header) {
                String purpose = switch (normaliseHeader(cellText(cell, formatter))) {
                    case "DISTRICT" -> "district";
                    case "PINCODE", "PIN" -> "pincode";
                    case "RATEPERBOX" -> "rate";
                    case "ODAAPPLICABLE" -> "odaApplicable";
                    case "ODACHARGE" -> "odaCharge";
                    default -> null;
                };
                if (purpose != null) {
                    columns.putIfAbsent(purpose, cell.getColumnIndex());
                }
            }
        }
        if (!columns.containsKey("rate") || !(columns.containsKey("pincode") || columns.containsKey("district"))) {
            throw new BusinessRuleException(
                    "The sheet needs a Rate Per Box column and a Pin Code or District column.");
        }
        return columns;
    }

    /** A numeric cell gives its number, whatever its display format; anything else gives its text. */
    private static String valueOf(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (type == CellType.NUMERIC) {
            return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
        }
        if (cell.getCellType() == CellType.FORMULA) {
            return type == CellType.STRING ? cell.getStringCellValue().trim() : "";
        }
        return cellText(cell, formatter).replace('\u00a0', ' ').trim();
    }
}
