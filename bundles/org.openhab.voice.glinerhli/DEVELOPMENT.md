# Development

This page explains how to run the integration tests of the add-on, which are located in `itests/org.openhab.voice.glinerhli.tests`.
All commands are run from the root of the repository.

## Test Kinds

- Most integration tests use stub models and need no setup.
- The real-model end-to-end tests (`EnglishE2EModelOSGiTest` and `GermanE2EModelOSGiTest`) run the default models against the Items in `demo-items.json`.
  The tests never download models: they are **skipped, not failed**, when the models are absent.

## Downloading the Models

The end-to-end tests read the models from `~/.cache/openhab-voice-glinerhli-test-models`.
The folder is outside of `target/`, so that `mvn clean` keeps the models.
It has the same structure as the `modelBasePath` of the add-on, with one folder per Hugging Face repository:

```text
~/.cache/openhab-voice-glinerhli-test-models
├── gliner/florian-h05--gliner2.5-multi-v1-onnx-int4
└── embedding/yuiseki--granite-embedding-97m-multilingual-r2-ONNX
```

Download the files with the [Hugging Face CLI](https://huggingface.co/docs/huggingface_hub/guides/cli), about 380 MB in total:

```bash
MODELS=~/.cache/openhab-voice-glinerhli-test-models

hf download florian-h05/gliner2.5-multi-v1-onnx-int4 \
  gliner2_config.json config.json tokenizer.json tokenizer_config.json \
  onnx/encoder_int4.onnx onnx/boundary.onnx onnx/classifier.onnx \
  --revision 53a68d3d001e1de6a4812300d951fb32986a8d9d \
  --local-dir "$MODELS/gliner/florian-h05--gliner2.5-multi-v1-onnx-int4"

hf download yuiseki/granite-embedding-97m-multilingual-r2-ONNX \
  config.json tokenizer.json tokenizer_config.json onnx/model_quantized.onnx \
  --revision 9639449beea46c2d70bc73c31458f71ad7eed838 \
  --local-dir "$MODELS/embedding/yuiseki--granite-embedding-97m-multilingual-r2-ONNX"
```

The repositories and revisions are the defaults of `GlinerHliConfiguration`.
When they change there, download the new ones: the tests use the default repositories and do not check the revision of the local files.

The following environment variables change what the tests use:

| Variable                 | Default                                        | Description                                            |
|--------------------------|------------------------------------------------|--------------------------------------------------------|
| `GLINERHLI_TEST_MODELS`  | `~/.cache/openhab-voice-glinerhli-test-models` | Folder the models are read from.                       |
| `GLINERHLI_TEST_REPO`    | `glinerRepoId` of the add-on                   | GLiNER repository, whose folder must be present.       |
| `GLINERHLI_TEST_VARIANT` | `glinerVariant` of the add-on                  | GLiNER variant, e.g. `fp32`, if the repository has it. |

## Running the Tests

Install the add-on first, as the integration tests run the installed bundle:

```bash
(cd bundles/org.openhab.voice.glinerhli && mvn install)
(cd itests/org.openhab.voice.glinerhli.tests && mvn install)
```

bnd only prints failures.
Check the number of run and skipped tests in the report, to see whether the end-to-end tests ran:

```bash
grep -o '<testsuite [^>]*' itests/org.openhab.voice.glinerhli.tests/target/test-reports/itest/*.xml \
  | grep -o 'tests="[0-9]*"\|skipped="[0-9]*"\|failures="[0-9]*"\|errors="[0-9]*"'
```

The end-to-end tests write a PASS or FAIL line for each case to `itests/org.openhab.voice.glinerhli.tests/target/e2e-reports/<test class>.txt`.

## Troubleshooting

- **bnd fails with "Invalid content checksum" or cannot resolve the run bundles:** the local openHAB Core snapshots have changed.
  Rebuild the indexes with `mvn install -pl bom/runtime-index,bom/test-index,bom/openhab-core-index`.
- **The run bundles are outdated after a dependency change:** resolve them again with `mvn install -DwithResolver` in the integration test project.
