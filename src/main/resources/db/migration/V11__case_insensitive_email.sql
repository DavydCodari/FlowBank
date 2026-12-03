CREATE UNIQUE INDEX uk_users_email_case_insensitive ON users (lower(email));
