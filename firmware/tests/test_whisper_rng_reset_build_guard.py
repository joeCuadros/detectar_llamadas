"""Non-model CMake source guards. No encoder/ASR loading, inference, Android or network."""
import hashlib,pathlib,subprocess,tempfile,unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
CMAKE=pathlib.Path('C:/Users/marro/AppData/Local/Android/Sdk/cmake/3.22.1/bin/cmake.exe')
MODULE=ROOT/'aplicativo/app/src/main/cpp/WhisperDecoderRngReset.cmake'
ORIGINAL=ROOT/'firmware/build/semantic-android-20261005/litert-bench/encoder-stage-h/native-source/control/whisper/src/whisper.cpp'
PATCHED=ROOT/'firmware/build/semantic-android-20261005/litert-bench/encoder-stage-h/native-source/reset/whisper/src/whisper.cpp'
ORIGINAL_SHA='cf3e1e1d1bd1f91649c946d8f4b87b079fe6f0847cdfbffeaf3239f8a028fc1c'
PATCHED_SHA='3e166dcc468e763d64bb4b2b3af76c59d1b653e17bbfce3e756f67379d139d7b'
class GuardTests(unittest.TestCase):
 def setUp(self):
  base=ROOT/'firmware/build/production-asr-rng-reset-20261005';base.mkdir(exist_ok=True)
  self.tmp=tempfile.TemporaryDirectory(prefix='nonmodel-cmake-',dir=base);self.d=pathlib.Path(self.tmp.name);self.src=self.d/'whisper.cpp'
 def tearDown(self):self.tmp.cleanup()
 def run_guard(self,data):
  if data is not None:self.src.write_bytes(data)
  script=self.d/'guard.cmake';script.write_bytes(('include("'+MODULE.as_posix()+'")\ncall_whisper_apply_decoder_rng_reset("'+self.src.as_posix()+'")\n').encode())
  return subprocess.run([str(CMAKE),'-P',str(script)],capture_output=True)
 def test_pinned_baseline_and_exact_one_line(self):
  original=ORIGINAL.read_bytes();self.assertEqual(hashlib.sha256(original).hexdigest(),ORIGINAL_SHA);r=self.run_guard(original);self.assertEqual(r.returncode,0,r.stderr);self.assertEqual(self.src.read_bytes(),PATCHED.read_bytes());self.assertEqual(hashlib.sha256(self.src.read_bytes()).hexdigest(),PATCHED_SHA)
 def test_idempotent_no_duplicate_no_write(self):
  r=self.run_guard(PATCHED.read_bytes());self.assertEqual(r.returncode,0,r.stderr);before=self.src.stat().st_mtime_ns;r=self.run_guard(None);self.assertEqual(r.returncode,0,r.stderr);self.assertEqual(self.src.stat().st_mtime_ns,before);self.assertEqual(self.src.read_bytes(),PATCHED.read_bytes())
 def test_unexpected_source_refused_unchanged(self):
  raw=ORIGINAL.read_bytes()+b'\n// unexpected\n';r=self.run_guard(raw);self.assertNotEqual(r.returncode,0);self.assertEqual(self.src.read_bytes(),raw)
 def test_newline_transformation_refused(self):
  raw=ORIGINAL.read_bytes().replace(b'\n',b'\r\n');r=self.run_guard(raw);self.assertNotEqual(r.returncode,0);self.assertEqual(self.src.read_bytes(),raw)
 def test_missing_source_refused(self):
  r=self.run_guard(None);self.assertNotEqual(r.returncode,0);self.assertFalse(self.src.exists())
 def test_corrupt_existing_patch_refused(self):
  raw=PATCHED.read_bytes().replace(b'state->decoders[0].rng = std::mt19937(0);',b'state->decoders[0].rng = std::mt19937(1);',1);r=self.run_guard(raw);self.assertNotEqual(r.returncode,0);self.assertEqual(self.src.read_bytes(),raw)
 def test_persistent_cmake_hook_preserves_fetch_pin(self):
  source=(ROOT/'aplicativo/app/src/main/cpp/CMakeLists.txt').read_text(encoding='utf-8');self.assertIn('166140e9a6d8a36f787a2bd77f8f44dd64874f12dd8359ff7c1f4f9acb86202e',source);self.assertEqual(source.count('call_whisper_apply_decoder_rng_reset('),1);self.assertLess(source.index('FetchContent_MakeAvailable'),source.index('call_whisper_apply_decoder_rng_reset'));self.assertLess(source.index('call_whisper_apply_decoder_rng_reset'),source.index('add_library(call_whisper'))
if __name__=='__main__':unittest.main()
