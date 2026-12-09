-- The Free plan covers up to 30 flats (was 15): most small standalone buildings, still without maintenance
-- billing or accounts. Basic is then recommended from 31 flats, and Standard from 51, where its 50 included
-- flats make it the better buy (Basic at 50 flats: 499 + 20 x 10 = 699, Standard's base price).
-- Each change applies only if the plan still has its seeded value, so an edit made in Billing -> Plans stays.
UPDATE plan SET max_flats = 30, included_flats = 30,
    description = 'For small buildings up to 30 flats: residents, visitors, notices and complaints.'
WHERE code = 'FREE' AND max_flats = 15 AND included_flats = 15;
UPDATE plan SET recommended_from_flats = 31 WHERE code = 'BASIC' AND recommended_from_flats = 16;
UPDATE plan SET recommended_from_flats = 51 WHERE code = 'STANDARD' AND recommended_from_flats = 31;
