"""Generates the tiny ONNX models and tokenizer used by ConfigurableOnnxEmbedderModelTest.

Requires: pip install onnx "tokenizers<0.23" (later versions changed the TemplateProcessing arguments)
Run from this directory: python generate.py
"""
import numpy as np
import onnx
from onnx import TensorProto, helper
from tokenizers import Tokenizer, models, pre_tokenizers, processors

VOCAB = {"[CLS]": 0, "[SEP]": 1, "hello": 2, "world": 3, "[UNK]": 4}
# One 4-dimensional row per token id; the model output is the row of each input token
TABLE = np.array([[1, 0, 0, 0], [0, 1, 0, 0], [0, 0, 3, 4], [2, 2, 0, 0], [0, 0, 0, 1]], dtype=np.float32)

tokenizer = Tokenizer(models.WordLevel(vocab=VOCAB, unk_token="[UNK]"))
tokenizer.pre_tokenizer = pre_tokenizers.WhitespaceSplit()
tokenizer.post_processor = processors.TemplateProcessing(single="[CLS] $A [SEP]",
                                                         special_tokens=[("[CLS]", 0), ("[SEP]", 1)])
tokenizer.save("tokenizer.json")


def save(name, id_type, extra_inputs, nodes_for_extra):
    table = helper.make_tensor("table", TensorProto.FLOAT, TABLE.shape, TABLE.flatten())
    inputs = [helper.make_tensor_value_info("input_ids", id_type, ["batch", "sequence"]),
              helper.make_tensor_value_info("attention_mask", id_type, ["batch", "sequence"])] + extra_inputs
    output = helper.make_tensor_value_info("last_hidden_state", TensorProto.FLOAT, ["batch", "sequence", 4])
    nodes = [helper.make_node("Gather", ["table", "input_ids"], ["gathered"]),
             # Zero the hidden states of masked tokens, so the mask input is used
             helper.make_node("Cast", ["attention_mask"], ["mask_float"], to=TensorProto.FLOAT),
             helper.make_node("Unsqueeze", ["mask_float", "last_axis"], ["mask_expanded"]),
             helper.make_node("Mul", ["gathered", "mask_expanded"], ["masked"])] + nodes_for_extra
    if not nodes_for_extra:
        nodes.append(helper.make_node("Identity", ["masked"], ["last_hidden_state"]))
    axis = helper.make_tensor("last_axis", TensorProto.INT64, [1], [-1])
    graph = helper.make_graph(nodes, name, inputs, [output], initializer=[table, axis])
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 17)])
    model.ir_version = 8
    onnx.checker.check_model(model)
    onnx.save(model, name)


# int32 text inputs and a float modality feature input as in EmbeddingGemma 2 ([num_image_tokens, 512]); the sum of
# the (empty) features is added, so the input is used
save("model_int32.onnx", TensorProto.INT32,
     [helper.make_tensor_value_info("image_features", TensorProto.FLOAT, ["num_image_tokens", 512])],
     [helper.make_node("ReduceSum", ["image_features"], ["feature_sum"], keepdims=0),
      helper.make_node("Add", ["masked", "feature_sum"], ["last_hidden_state"])])
# An input of a type the embedder cannot feed
save("model_bool_input.onnx", TensorProto.INT64,
     [helper.make_tensor_value_info("use_cache", TensorProto.BOOL, [1])], [])


def save_graph(name, inputs, outputs, nodes):
    table = helper.make_tensor("table", TensorProto.FLOAT, TABLE.shape, TABLE.flatten())
    axis = helper.make_tensor("last_axis", TensorProto.INT64, [1], [-1])
    sequence_axis = helper.make_tensor("sequence_axis", TensorProto.INT64, [1], [1])
    graph = helper.make_graph(nodes, name, inputs, outputs, initializer=[table, axis, sequence_axis])
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 18)])
    model.ir_version = 8
    onnx.checker.check_model(model)
    onnx.save(model, name)


def int64_input(input_name):
    return helper.make_tensor_value_info(input_name, TensorProto.INT64, ["batch", "sequence"])


def unsqueezed_float(input_name):
    return [helper.make_node("Cast", [input_name], [input_name + "_float"], to=TensorProto.FLOAT),
            helper.make_node("Unsqueeze", [input_name + "_float", "last_axis"], [input_name + "_expanded"])]


# BERT-style export with token_type_ids and an already pooled sentence_embedding next to the token states. The token
# type ids are added to the token states, so only all-zero segment ids leave them unchanged. The sentence embedding is
# the maximum over the sequence, so it differs from the mean of the token states.
save_graph("model_sentence_embedding.onnx",
           [int64_input("input_ids"), int64_input("attention_mask"), int64_input("token_type_ids")],
           [helper.make_tensor_value_info("last_hidden_state", TensorProto.FLOAT, ["batch", "sequence", 4]),
            helper.make_tensor_value_info("sentence_embedding", TensorProto.FLOAT, ["batch", 4])],
           [helper.make_node("Gather", ["table", "input_ids"], ["gathered"])]
           + unsqueezed_float("attention_mask") + unsqueezed_float("token_type_ids")
           + [helper.make_node("Mul", ["gathered", "attention_mask_expanded"], ["masked"]),
              helper.make_node("Add", ["masked", "token_type_ids_expanded"], ["last_hidden_state"]),
              helper.make_node("ReduceMax", ["last_hidden_state", "sequence_axis"], ["sentence_embedding"],
                               keepdims=0)])
# Export without attention_mask that takes explicit position_ids and emits a pooled output of another name: the sum of
# the token rows weighted by their position, so only the positions 0..n-1 give the expected vector
save_graph("model_position_pooled.onnx",
           [int64_input("input_ids"), int64_input("position_ids")],
           [helper.make_tensor_value_info("embeddings", TensorProto.FLOAT, ["batch", 4])],
           [helper.make_node("Gather", ["table", "input_ids"], ["gathered"])]
           + unsqueezed_float("position_ids")
           + [helper.make_node("Mul", ["gathered", "position_ids_expanded"], ["weighted"]),
              helper.make_node("ReduceSum", ["weighted", "sequence_axis"], ["embeddings"], keepdims=0)])
