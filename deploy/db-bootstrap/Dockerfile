# One-off database initialisation on Railway (see bootstrap.sh). NOT the application image, which is
# built by the Dockerfile in the repository root. schema.sql is copied next to this file from
# backend/db/schema.sql before the upload, so there is only one schema.
FROM mysql:9
COPY bootstrap.sh schema.sql /bootstrap/
# No administrator rights are needed inside this container.
USER mysql
ENTRYPOINT ["bash", "/bootstrap/bootstrap.sh"]
CMD []
