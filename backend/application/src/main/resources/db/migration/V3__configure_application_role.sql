ALTER ROLE finance_app
    WITH LOGIN
    PASSWORD '${finance_app_password}'
    NOSUPERUSER
    NOBYPASSRLS;
