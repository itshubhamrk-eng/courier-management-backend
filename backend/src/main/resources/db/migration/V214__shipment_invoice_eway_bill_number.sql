-- E-Way Bill No per consignor invoice (owner, 2027-01-02). Required by the booking when that
-- invoice's value is over the company's E-Way Bill limit, optional below it. NULL = none typed.
-- 14 wide: NIC numbers are 12 digits, 14 from 1 January 2027 (GSTN advisory).
ALTER TABLE shipment_invoices ADD COLUMN eway_bill_number VARCHAR(14) NULL;
