"""Enumerate Windows DirectShow input names without opening a stream."""
import ctypes as c
from uuid import UUID

def names():
    ole=c.OleDLL('ole32')
    auto=c.WinDLL('oleaut32')
    ptr=c.c_void_p
    def guid(value):
        return c.create_string_buffer(UUID(value).bytes_le)
    def call(obj,index,types,*args):
        address=c.cast(obj,c.POINTER(c.POINTER(ptr))).contents[index]
        return c.WINFUNCTYPE(c.c_long,ptr,*types)(address)(obj,*args)
    def release(obj):
        if obj:call(obj,2,())
    dev,enum=ptr(),ptr()
    # Match the current apartment if another library already initialized COM.
    init=c.WinDLL('ole32').CoInitializeEx(None,2)
    try:
        ole.CoCreateInstance(guid('62be5d10-60eb-11d0-bd3b-00a0c911ce86'),None,1,
            guid('29840822-5b84-11d0-bd3b-00a0c911ce86'),c.byref(dev))
        if call(dev,3,(ptr,ptr,c.c_ulong),guid('860bb310-5d01-11d0-bd3b-00a0c911ce86'),c.byref(enum),0)!=0:
            return []
        found=[]
        mon=ptr()
        while call(enum,3,(c.c_ulong,ptr,ptr),1,c.byref(mon),None)==0:
            bag=ptr()
            value=c.create_string_buffer(24)
            name=''
            try:
                if call(mon,9,(ptr,ptr,ptr,ptr),None,None,guid('55272a00-42cb-11ce-8135-00aa004bb851'),c.byref(bag))==0:
                    if call(bag,3,(c.c_wchar_p,ptr,ptr),'FriendlyName',value,None)==0 and c.c_ushort.from_buffer(value).value==8:
                        name=c.c_wchar_p.from_buffer(value,8).value or ''
                found.append(name)
            finally:
                auto.VariantClear(value)
                release(bag)
                release(mon)
        return found
    finally:
        release(enum)
        release(dev)
        if init>=0:ole.CoUninitialize()

if __name__=='__main__':
    for i,name in enumerate(names()):print(i,name)
