package com.courier.shared.gst;

/**
 * GST Unique Quantity Codes (UQC) an item's quantity is stated in on an invoice and an
 * E-Way Bill. Stored by name. The list follows the GST portal's UQC master as commonly
 * published; confirm it against the E-Way Bill API's own master (and its numeric or text
 * codes) when the GSP integration is built.
 */
public enum QuantityUnit {
    BAG("Bags"), BAL("Bale"), BDL("Bundles"), BKL("Buckles"), BOU("Billion of units"), BOX("Box"),
    BTL("Bottles"), BUN("Bunches"), CAN("Cans"), CBM("Cubic meters"), CCM("Cubic centimeters"),
    CMS("Centimeters"), CTN("Cartons"), DOZ("Dozens"), DRM("Drums"), GGK("Great gross"), GMS("Grammes"),
    GRS("Gross"), GYD("Gross yards"), KGS("Kilograms"), KLR("Kilolitre"), KME("Kilometre"),
    LTR("Litres"), MLT("Millilitre"), MTR("Meters"), MTS("Metric ton"), NOS("Numbers"), OTH("Others"),
    PAC("Packs"), PCS("Pieces"), PRS("Pairs"), QTL("Quintal"), ROL("Rolls"), SET("Sets"),
    SQF("Square feet"), SQM("Square meters"), SQY("Square yards"), TBS("Tablets"), TGM("Ten grams"),
    THD("Thousands"), TON("Tonnes"), TUB("Tubes"), UGS("US gallons"), UNT("Units"), YDS("Yards");

    private final String label;

    QuantityUnit(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
