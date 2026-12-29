# Federated Learning: Readiness and blockers

Federated Learning is deliberately not enabled in this build.

A real federated training system requires all of the following:
1. A model that can be trained or fine-tuned locally. The existing ONNX wake-word and VAD models are used for inference; the app does not currently ship training graphs, optimizer state, or trainable weights.
2. A device-side training loop with bounded CPU/NPU, memory, battery and thermal budgets.
3. A versioned aggregation coordinator and authenticated round lifecycle.
4. Secure aggregation or an equivalent mechanism so the coordinator cannot inspect one device's raw update.
5. Differential privacy and clipping/noise parameters appropriate to the model and threat model.
6. Explicit opt-in, a transparent data-use notice, a pause/withdraw control and deletion/retention rules.
7. A test fleet with several clients and repeatable convergence, regression and poisoning-resistance tests.

The current repository has no deployed aggregation endpoint or trainable client model. Therefore the app does not collect or upload training updates. It must not label local macros, RAG retrieval, crash recovery or ordinary preference sync as Federated Learning.

A future implementation should begin with a narrow, non-sensitive model and a separately reviewed coordinator. It should not train on raw conversations, contacts, screenshots, camera frames, messages, passwords or personal memory.
