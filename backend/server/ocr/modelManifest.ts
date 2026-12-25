/**
 * Every model file the local OCR engine can load, pinned to one revision and checked by SHA-256.
 * Source: https://github.com/PT-Perkasa-Pilar-Utama/ppu-paddle-ocr-models (PaddleOCR PP-OCRv5/v6, Apache-2.0).
 */
export const MODEL_REVISION = '60c7c79a407c434c4dee94221703fd3278471f57';

export type ModelGroup =
  | 'live'
  | 'balanced'
  | 'max'
  | 'dictionary'
  | 'document'
  | `script:${ScriptReader}`;

/** Scripts that need their own recognizer because the PP-OCRv6 base model cannot read them. */
export type ScriptReader = 'devanagari' | 'telugu' | 'tamil' | 'arabic' | 'korean' | 'cyrillic';

export interface ModelFile {
  group: ModelGroup;
  path: string;
  bytes: number;
  sha256: string;
}

export const MODEL_FILES: readonly ModelFile[] = [
  { group: 'balanced', path: 'recognition/ort/PP-OCRv6_small_rec.ort', bytes: 21290816, sha256: '40bccd9fa3ae2d14d724bf9d020c8f0edfc801489477b92f7449162a538366df' },
  { group: 'dictionary', path: 'recognition/ppocrv6_dict.txt', bytes: 74948, sha256: '41557512862dfe31970cf22407742b629725461dd84c0d8771bde9c87c2202c8' },
  { group: 'document', path: 'correction/PP-LCNet_x0_25_textline_ori.onnx', bytes: 995895, sha256: '44dd0033f5215447fdce5f9333883c155806aebbb6bd00964d4a9b20e05d44b9' },
  { group: 'document', path: 'correction/PP-LCNet_x1_0_doc_ori.onnx', bytes: 6715311, sha256: 'd85b3185075afca1a83157f73eac2e52b598d72e9d47dd19cc4a2f3605e23e3f' },
  { group: 'document', path: 'correction/UVDoc_grid.onnx', bytes: 31587333, sha256: '5f7c399b3ecd8c9ba965cfa0a8ec5f5dd6e3ca6deef7b61a47b1b10dea54f168' },
  { group: 'document', path: 'formula/pix2text-mfr-int8_decoder.onnx', bytes: 9294554, sha256: 'e13b85a47701d8a45754a92109eea0e064d167808f34b64e3ee4a58d672d106d' },
  { group: 'document', path: 'formula/pix2text-mfr-int8_decoder_with_past.onnx', bytes: 8021211, sha256: '8c872acc11d0d8dbb7a07f1da49942456c5cdd5c2fda90fdea2b56c7a35af8e1' },
  { group: 'document', path: 'formula/pix2text-mfr-int8_encoder.onnx', bytes: 23895824, sha256: '7a1a0b2152f4b2fc0ab86ca1de47224724e4198ba237f3d75650175427184d12' },
  { group: 'document', path: 'formula/pix2text-mfr_tokenizer.json', bytes: 39161, sha256: '3e2ab757277d22639bec28c9d7972e352d3d1dba223051fa674002dc5ab64df3' },
  { group: 'document', path: 'layout/PP-DocLayoutV3.onnx', bytes: 129920689, sha256: 'dc5670ebbb42e2ba4e41395fc55e8217b007134e8b9e35023d592a8fe040a288' },
  { group: 'document', path: 'table/SLANet_plus_official.onnx', bytes: 7782138, sha256: '7790c0c13ce064782c9d22ebeb16b4da8216f83d3ba576da962c106ef58386da' },
  { group: 'live', path: 'detection/ort/PP-OCRv6_tiny_det.ort', bytes: 1882568, sha256: '2816e82d26a09d6af722492f80f3059d458377c084eca88f34d84ddf9b385580' },
  { group: 'live', path: 'recognition/ort/PP-OCRv6_tiny_rec.ort', bytes: 4530048, sha256: 'efc46adf1bde1e05b58748268abb0e71791bfa8616c435676bbca13d1ea47767' },
  { group: 'live', path: 'recognition/ppocrv6_tiny_dict.txt', bytes: 27157, sha256: '2f3717bbd530b681b6db3be35cc485e8a41a932b9558b833986bf0894eb21f2d' },
  { group: 'max', path: 'recognition/ort/PP-OCRv6_medium_rec.ort', bytes: 76691568, sha256: '14bf37252c87d2359764466c751d17787a28c9c5cbd5d64059a6f49b9dbd4ab4' },
  { group: 'script:arabic', path: 'recognition/multi/arabic/v5/arabic_PP-OCRv5_mobile_rec_infer.onnx', bytes: 8023442, sha256: 'b58f7d1cc7200566aae1d56ac26c17942881958ed100ac5a07d9a6e67150cbef' },
  { group: 'script:arabic', path: 'recognition/multi/arabic/v5/ppocrv5_arabic_dict.txt', bytes: 2370, sha256: 'f6b5baf1335408e6e1fb5cc6e8268a26769f549c2bb37268e72a6804fe269b4c' },
  { group: 'script:cyrillic', path: 'recognition/multi/cyrillic/v5/cyrillic_PP-OCRv5_mobile_rec_infer.onnx', bytes: 8073294, sha256: '0d91040605ef7bdca6868fad6cad1664840d031e9f6d40d54607df5b50fa280a' },
  { group: 'script:cyrillic', path: 'recognition/multi/cyrillic/v5/ppocrv5_cyrillic_dict.txt', bytes: 2782, sha256: '90822a96058eb83f8e637ace75f90cbd36c41253f9dbdfb88fcf5a2bdd50d669' },
  { group: 'script:devanagari', path: 'recognition/multi/devanagari/v5/devanagari_PP-OCRv5_mobile_rec_infer.onnx', bytes: 7936806, sha256: '932e2d53fafdfd929131c4e20133f49901288e8ec1ba03b18317a4780b21f3ce' },
  { group: 'script:devanagari', path: 'recognition/multi/devanagari/v5/ppocrv5_devanagari_dict.txt', bytes: 1944, sha256: '4bfb5fc511c24da3b1f3a582ae4e07ecd16601997b70b864bb34e111fc646cfe' },
  { group: 'script:korean', path: 'recognition/multi/korean/v5/korean_PP-OCRv5_mobile_rec_infer.onnx', bytes: 13443278, sha256: 'ee0dfde503d787c91fd0455daae2eb85311b4b5bdcddf85a54d8c1e0adc157de' },
  { group: 'script:korean', path: 'recognition/multi/korean/v5/ppocrv5_korean_dict.txt', bytes: 47452, sha256: 'a3792cbb41215a43e555e16ff4a7f7b18db5dd80cd058637098f0d872f2dd9d6' },
  { group: 'script:tamil', path: 'recognition/multi/ta/v5/ppocrv5_ta_dict.txt', bytes: 1724, sha256: 'ed4c188a82743f6067809d004be1b320b3d2c53c849a9ca83f8e47e7bcd6010f' },
  { group: 'script:tamil', path: 'recognition/multi/ta/v5/ta_PP-OCRv5_mobile_rec_infer.onnx', bytes: 7910186, sha256: '99734f0d198fddc89869dcce54cab4c8330898bac6ab4a192ee5aef4debb023b' },
  { group: 'script:telugu', path: 'recognition/multi/te/v5/ppocrv5_te_dict.txt', bytes: 1832, sha256: '3b4fa5b9a85676c59681df9155612b86d61a407a2abb074f729ae66e41301a57' },
  { group: 'script:telugu', path: 'recognition/multi/te/v5/te_PP-OCRv5_mobile_rec_infer.onnx', bytes: 7923254, sha256: 'e068d1331426f686bcffa65b04d295359f2615429100119482e7687e91420504' },
];
