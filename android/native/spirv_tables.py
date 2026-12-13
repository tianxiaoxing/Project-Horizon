# SPDX-License-Identifier: MIT
"""Generate the same SPIRV-Tools tables as the pinned NDK's Android.mk."""
from pathlib import Path
import subprocess
import sys

root, dest = map(Path, sys.argv[1:])
dest.mkdir(exist_ok=True, parents=True)
headers = root/'external/spirv-headers/include/spirv'
grammar = headers/'unified1'
def generate(tool, *args):
    subprocess.run([sys.executable, root/'utils'/(tool+'.py'), *args], check=True, cwd=dest)

tables = 'generate_grammar_tables'
generate(tables, '--spirv-core-grammar='+str(grammar/'spirv.core.grammar.json'),
    *['--extinst-'+arg+'-grammar='+str(grammar/('extinst.'+name+'.grammar.json'))
      for arg,name in [('glsl','glsl.std.450'),('opencl','opencl.std.100'),
                       ('debuginfo','debuginfo'),('cldebuginfo100','opencl.debuginfo.100')]],
    '--core-insts-output=core.insts-unified1.inc','--glsl-insts-output=glsl.std.450.insts.inc',
    '--opencl-insts-output=opencl.std.insts.inc','--operand-kinds-output=operand.kinds-unified1.inc',
    '--extension-enum-output=extension_enum.inc','--enum-string-mapping-output=enum_string_mapping.inc')
for name,header,prefix in [
    ('debuginfo','DebugInfo',''),('opencl.debuginfo.100','OpenCLDebugInfo100','CLDEBUG100_'),
    ('nonsemantic.shader.debuginfo.100','NonSemanticShaderDebugInfo100','SHDEBUG100_'),
    ('spv-amd-gcn-shader',None,''),('spv-amd-shader-ballot',None,''),
    ('spv-amd-shader-explicit-vertex-parameter',None,''),('spv-amd-shader-trinary-minmax',None,''),
    ('nonsemantic.clspvreflection',None,'')]:
    src = str(grammar/('extinst.'+name+'.grammar.json'))
    generate(tables,'--extinst-vendor-grammar='+src,'--vendor-insts-output='+name+'.insts.inc',
             '--vendor-operand-kind-prefix='+prefix)
    if header:
        generate('generate_language_headers','--extinst-grammar='+src,'--extinst-output-path='+str(dest/(header+'.h')))
generate('generate_registry_tables','--xml='+str(headers/'spir-v.xml'),'--generator-output=generators.inc')
generate('update_build_version',root/'CHANGES',dest/'build-version.inc')
