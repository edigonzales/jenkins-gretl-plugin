CREATE TABLE ${processingSchema}.gretl_demo_point (
    location geometry(Point, 2056) NOT NULL
);

INSERT INTO ${processingSchema}.gretl_demo_point (location)
VALUES (ST_SetSRID(ST_MakePoint(2600000, 1200000), 2056));
