-- Some master pincode rows are named after their own code, so bookings to them stored the pincode
-- ("411005") as the destination city. New bookings now use "Area, District"; this repairs the rows
-- already written. Only a value that is exactly the pincode is touched.
--
-- shipments.to_city and manifests.destination_city are matched by text when a shipment is loaded, so
-- both are rewritten from the same source in the same migration.

UPDATE shipments s
    JOIN master_pincodes p ON p.code = s.delivery_pincode
        AND p.company_id = UNHEX('00000000000000000000000000000001')
    JOIN master_areas a ON a.id = p.area_id
    JOIN master_cities c ON c.id = a.city_id
    JOIN master_districts d ON d.id = c.district_id
SET s.to_city = LEFT(CONCAT(a.name, ', ', d.name), 120)
WHERE s.to_city = s.delivery_pincode;

UPDATE manifests m
    JOIN master_pincodes p ON p.code = m.destination_city
        AND p.company_id = UNHEX('00000000000000000000000000000001')
    JOIN master_areas a ON a.id = p.area_id
    JOIN master_cities c ON c.id = a.city_id
    JOIN master_districts d ON d.id = c.district_id
SET m.destination_city = LEFT(CONCAT(a.name, ', ', d.name), 120);
