-- CFT (kg per cubic foot) per TBB customer: volumetric weight of their bookings is
-- cubic feet x CFT. NULL keeps the standard volumetric divisor.
ALTER TABLE customers ADD COLUMN cft DECIMAL(6,2) NULL;
