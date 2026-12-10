-- Creates the application database and a dedicated user.
-- Run with:  psql -U postgres -f scripts/create-database.sql
-- Then start the app with DB_USERNAME=booking_app DB_PASSWORD=booking_app
-- (or keep using the postgres user and skip the role part).

CREATE ROLE booking_app WITH LOGIN PASSWORD 'booking_app';
CREATE DATABASE ticket_booking OWNER booking_app;
