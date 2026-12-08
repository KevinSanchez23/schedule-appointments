-- Local copy of users, built from user-service's UserRegistered events
CREATE TABLE known_user (
    id    UUID PRIMARY KEY,
    name  VARCHAR(100) NOT NULL,
    email VARCHAR(254) NOT NULL,
    role  VARCHAR(20)  NOT NULL
);
