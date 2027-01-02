package providers

var DeepSeekHarness = Spec{
	ID:        "dsh",
	Name:      "DeepSeek Harness",
	Transport: ACP,
	Efforts:   []string{},
	Chat:      Chat{Interrupt: true, SendWhileWorking: true},
}
