-- Keep the admin row and its strategies. Only invalidate the original seed hash.
UPDATE "user" SET password_hash = '!bootstrap-pending!'
WHERE username = 'admin' AND role = 'ADMIN' AND password_hash = '$2b$12$Tl95ghnjEq0cXHQLW6ao5uyFpXEmPiqNsvi8gGcLeq0oSU9LQQm66';
