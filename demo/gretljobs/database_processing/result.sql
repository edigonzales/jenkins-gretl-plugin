DO '
BEGIN
    CREATE TABLE gretl_output.gretl_demo_result AS
    SELECT ST_AsText(location) AS wkt, ST_SRID(location) AS srid
    FROM gretl_input.gretl_demo_point WHERE NOT ST_IsEmpty(location);

    IF NOT EXISTS (SELECT 1 FROM gretl_output.gretl_demo_result) THEN
        RAISE no_data_found;
    END IF;
EXCEPTION
    WHEN invalid_schema_name OR undefined_table OR undefined_column OR no_data_found THEN
        RAISE EXCEPTION ''Der für die Fortsetzung benötigte Processing-Zustand fehlt.'';
END;
';
