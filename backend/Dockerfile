FROM golang:1.27.4-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -mod=readonly -trimpath -o /vendguard .

FROM alpine:3.23
RUN apk add --no-cache ca-certificates tzdata && addgroup -S vendguard && adduser -S -G vendguard vendguard
COPY --from=build /vendguard /usr/local/bin/vendguard
USER vendguard
EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/vendguard"]
