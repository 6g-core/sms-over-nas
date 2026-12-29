module github.com/6g-core/sms-over-nas/core/bridge

go 1.26.0

require (
	github.com/acore2026/free6gc-api-go v0.0.0
	github.com/acore2026/free6gc-lib v0.0.0-20261012020000-67c59b2e7453
	google.golang.org/grpc v1.79.3
)

require (
	github.com/acore2026/free6gc/ec/acf v0.0.0
	github.com/golang-jwt/jwt/v5 v5.3.1 // indirect
	github.com/golang/protobuf v1.5.4
	github.com/sirupsen/logrus v1.10.0 // indirect
	github.com/tim-ywliu/nested-logrus-formatter v1.3.2 // indirect
	go.opentelemetry.io/otel/sdk/metric v1.45.0 // indirect
	golang.org/x/net v0.58.0 // indirect
	golang.org/x/sys v0.47.0 // indirect
	golang.org/x/text v0.41.0 // indirect
	google.golang.org/genproto/googleapis/rpc v0.0.0-20251202230838-ff82c1b0f217 // indirect
	google.golang.org/protobuf v1.36.11 // indirect
)

replace github.com/acore2026/free6gc-api-go => ../../external/free6gc/free6gc-api-go

replace github.com/acore2026/free6gc/ec/acf => ../../external/free6gc/ec/acn/acf
