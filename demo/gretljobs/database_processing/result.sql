SET LOCAL gretl.processing_schema TO ${processingSchema};

DO '
DECLARE
    processing_schema text := current_setting(''gretl.processing_schema'');
    has_point boolean;
BEGIN
    EXECUTE format(
        ''CREATE TABLE %1$I.gretl_demo_result AS
          SELECT ST_AsText(location) AS wkt, ST_SRID(location) AS srid
          FROM %1$I.gretl_demo_point WHERE NOT ST_IsEmpty(location)'',
        processing_schema
    );
    EXECUTE format(
        ''SELECT EXISTS (SELECT 1 FROM %I.gretl_demo_result)'', processing_schema
    ) INTO has_point;
    IF NOT has_point THEN
        RAISE no_data_found;
    END IF;
EXCEPTION
    WHEN invalid_schema_name OR undefined_table OR undefined_column OR no_data_found THEN
        RAISE EXCEPTION ''Der für die Fortsetzung benötigte Processing-Zustand fehlt.'';
END;
';
