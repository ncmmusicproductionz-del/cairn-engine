import os
HERE = os.path.dirname(os.path.abspath(__file__))
# TestArea.java is the template, written out for the compiler.
import shutil
shutil.copy(os.path.join(HERE, 'TestArea.template.java'), os.path.join(HERE, 'src/cairn/render/TestArea.java'))
print('generated')
